package net.extrasensors.phone.stats

import net.extrasensors.phone.data.DayTagRow
import net.extrasensors.phone.data.HrvRow
import net.extrasensors.shared.DailyAdvice
import net.extrasensors.shared.HrvContext
import net.extrasensors.shared.HrvDaily
import net.extrasensors.shared.HrvMeasurement
import net.extrasensors.shared.HrvStats
import net.extrasensors.shared.HrvStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

fun HrvRow.toShared() = HrvMeasurement(
    timeMillis, rmssdMs, meanHr, beats, durationMs, context, sdnnMs, pnn50, stressIndex, ibiList(), edaPeaksPerMin, edaMean,
)

/** Ponto do gráfico de estresse do dia: uma checagem automática diurna. */
data class StressPoint(val row: HrvRow, val stressIndex: Double, val pct: Int?)

data class TodayStress(
    val hrvToday: Double?,
    val fromNight: Boolean,
    val status: HrvStatus?,
    val energyPct: Int?,
    val stressPct: Int?,
    val lastStressAt: Long?,
    val advice: String,
)

data class TagEffect(val tag: String, val changePct: Int, val taggedDays: Int, val otherDays: Int)

object StressDaily {
    private const val DAY = 86_400_000L
    private fun date(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /**
     * Valor de recuperação de cada dia: mediana da HRV noturna automática; sem noite, a média das
     * medições manuais do dia. As checagens diurnas (estresse) não entram aqui.
     */
    fun dailyRecovery(rows: List<HrvRow>, zone: ZoneId): Map<LocalDate, Double> {
        val nightly = HrvDaily.nightly(rows.map { it.toShared() }, zone)
        val manual = rows.filter { it.context == HrvContext.MANUAL }.groupBy { date(it.timeMillis, zone) }
            .mapValues { (_, v) -> v.map { it.rmssdMs }.average() }
        return (manual + nightly).toSortedMap()
    }

    /** Série diária de recuperação no período, com a faixa pessoal (7 dias anteriores) de cada dia. */
    fun recoverySeries(rows: List<HrvRow>, from: Long, to: Long, zone: ZoneId): List<HrvPoint> {
        val daily = dailyRecovery(rows, zone)
        val fromDay = date(from, zone)
        val toDay = date(to - 1, zone)
        return daily.filterKeys { it in fromDay..toDay }.map { (d, v) ->
            val b = HrvDaily.nightlyBaseline(daily, d, zone)
            val hr = rows.filter { date(it.timeMillis, zone) == d && it.context != HrvContext.DAY }.map { it.meanHr }
            HrvPoint(d.atTime(4, 0).atZone(zone).toInstant().toEpochMilli(), v, hr.takeIf { it.isNotEmpty() }?.average() ?: 0.0,
                b?.lowMs, b?.highMs, b?.status(v))
        }
    }

    /** Checagens diurnas no período, com o percentil pessoal de cada uma (30 dias anteriores). */
    fun stressSeries(rows: List<HrvRow>, from: Long, to: Long): List<StressPoint> {
        val day = rows.filter { it.context == HrvContext.DAY && it.stressIndex != null }.sortedBy { it.timeMillis }
        return day.filter { it.timeMillis in from until to }.map { r ->
            val refs = day.filter { it.timeMillis < r.timeMillis && it.timeMillis >= r.timeMillis - 30 * DAY }.map { it.stressIndex!! }
            StressPoint(r, r.stressIndex!!, HrvDaily.percentile(r.stressIndex, refs, minRefs = 10))
        }
    }

    fun today(rows: List<HrvRow>, today: LocalDate, zone: ZoneId, now: Long): TodayStress {
        val all = rows.map { it.toShared() }
        val daily = dailyRecovery(rows, zone)
        val nightly = HrvDaily.nightly(all, zone)
        val value = daily[today]
        val status = value?.let { HrvDaily.nightlyBaseline(daily, today, zone)?.status(it) }
        val energy = HrvDaily.energy(nightly, today)
        val lastDay = all.filter { it.context == HrvContext.DAY && it.stressIndex != null }.maxByOrNull { it.timeMillis }
        return TodayStress(
            hrvToday = value,
            fromNight = nightly.containsKey(today),
            status = status,
            energyPct = energy,
            stressPct = HrvDaily.stress(all, now),
            lastStressAt = lastDay?.timeMillis,
            advice = DailyAdvice.forRecovery(status, energy),
        )
    }

    /**
     * Efeito de cada etiqueta na recuperação: a etiqueta do dia D é comparada pela recuperação
     * da manhã seguinte (D+1). Variação da média dos dias com a etiqueta contra os dias sem ela,
     * nos últimos [days] dias. Exige 3 dias de cada lado para não tirar conclusão do acaso.
     */
    fun tagEffects(rows: List<HrvRow>, tags: List<DayTagRow>, today: LocalDate, zone: ZoneId, days: Long = 90): List<TagEffect> {
        val daily = dailyRecovery(rows, zone)
        val window = (1..days).map { today.minusDays(it) }.filter { daily.containsKey(it.plusDays(1)) }
        val byDay = tags.groupBy({ LocalDate.ofEpochDay(it.epochDay) }, { it.tag })
        return tags.map { it.tag }.distinct().mapNotNull { tag ->
            val with = window.filter { byDay[it]?.contains(tag) == true }.map { daily.getValue(it.plusDays(1)) }
            val without = window.filter { byDay[it]?.contains(tag) != true }.map { daily.getValue(it.plusDays(1)) }
            if (with.size < 3 || without.size < 3) null
            else TagEffect(tag, kotlin.math.round((with.average() / without.average() - 1) * 100).toInt(), with.size, without.size)
        }.sortedBy { it.changePct }
    }

    val TAGS = listOf("Álcool", "Treino forte", "Dormi mal", "Café à tarde", "Refeição tarde", "Estresse no trabalho", "Doente", "Viagem")
}
