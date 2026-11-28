package net.extrasensors.shared

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.sqrt

/** Métricas de HRV no domínio do tempo, a partir dos intervalos aceitos (ms). */
data class HrvMetrics(val sdnnMs: Double, val pnn50: Double, val stressIndex: Double)

object HrvMetricsCalc {
    /**
     * - SDNN: desvio-padrão dos intervalos.
     * - pNN50: % de diferenças sucessivas acima de 50 ms.
     * - Índice de estresse: o de Baevsky na forma usada pelo Kubios, √(AMo / (2·Mo·MxDMn)),
     *   com histograma de 50 ms; AMo em %, Mo e MxDMn em segundos. Em repouso costuma ficar
     *   perto de 7 a 12; valores mais altos indicam mais ativação simpática.
     */
    fun compute(ibis: List<Int>): HrvMetrics? {
        if (ibis.size < 20) return null
        val mean = ibis.average()
        val sdnn = sqrt(ibis.sumOf { (it - mean) * (it - mean) } / (ibis.size - 1))
        val diffs = ibis.zipWithNext { a, b -> abs(b - a) }
        val pnn50 = 100.0 * diffs.count { it > 50 } / diffs.size
        val bins = ibis.groupingBy { it / 50 }.eachCount()
        val (modeBin, modeCount) = bins.maxBy { it.value }
        val mo = (modeBin * 50 + 25) / 1000.0
        val amo = 100.0 * modeCount / ibis.size
        val range = ((ibis.max() - ibis.min()).coerceAtLeast(50)) / 1000.0
        val si = sqrt(amo / (2 * mo * range))
        return HrvMetrics(sdnn, pnn50, si)
    }
}

/** Conselho do dia a partir da recuperação (HRV noturna ou da manhã contra a sua faixa). */
object DailyAdvice {
    fun forRecovery(status: HrvStatus?, energyPct: Int?): String = when {
        status == null && energyPct == null ->
            "Ainda formando sua referência: com algumas noites de medição o app passa a comparar com o seu normal."
        status == HrvStatus.BELOW || (energyPct != null && energyPct < 25) ->
            "Recuperação baixa hoje. Prefira treino leve (caminhada, alongamento), evite decisões importantes se puder, " +
                "hidrate-se e tente dormir mais cedo."
        status == HrvStatus.ABOVE || (energyPct != null && energyPct > 75) ->
            "Bem recuperado. Bom dia para um treino mais intenso ou para tarefas que pedem mais energia."
        else -> "Recuperação dentro do seu normal. Dia para manter a rotina; ouça o corpo no treino."
    }
}

object HrvDaily {
    private fun date(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /** HRV noturna de cada manhã: mediana das medições automáticas da noite (0h–6h), pela data do despertar. */
    fun nightly(measurements: List<HrvMeasurement>, zone: ZoneId): Map<LocalDate, Double> =
        measurements.filter { it.context == HrvContext.NIGHT }
            .groupBy { date(it.timeMillis, zone) }
            .mapValues { (_, v) -> median(v.map { it.rmssdMs }) }
            .toSortedMap()

    fun median(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /**
     * Percentil pessoal (0–100): % das suas referências abaixo de [value].
     * Nulo com menos de [minRefs] referências, para não dar um número sem base.
     */
    fun percentile(value: Double, refs: List<Double>, minRefs: Int = 7): Int? {
        if (refs.size < minRefs) return null
        return (100.0 * refs.count { it < value } / refs.size).toInt()
    }

    /**
     * Energia de hoje: percentil da HRV noturna de hoje entre as 30 noites anteriores.
     * Estresse: percentil do índice de estresse da medição diurna mais recente entre as dos 30 dias anteriores.
     */
    fun energy(nightly: Map<LocalDate, Double>, day: LocalDate): Int? {
        val today = nightly[day] ?: return null
        val refs = nightly.filterKeys { it < day && it >= day.minusDays(30) }.values.toList()
        return percentile(today, refs)
    }

    /** Faixa pessoal da HRV noturna: média ± desvio de ln das medianas das 7 noites anteriores. */
    fun nightlyBaseline(nightly: Map<LocalDate, Double>, day: LocalDate, zone: ZoneId): HrvBaseline? {
        val pseudo = nightly.map { (d, v) ->
            HrvMeasurement(d.atTime(4, 0).atZone(zone).toInstant().toEpochMilli(), v, 0.0, 0, 0, HrvContext.NIGHT)
        }
        return HrvStats.baseline(pseudo, day.atStartOfDay(zone).toInstant().toEpochMilli())
    }

    fun stress(measurements: List<HrvMeasurement>, at: Long): Int? {
        val day = measurements.filter { it.context == HrvContext.DAY && it.stressIndex != null }
        val latest = day.filter { it.timeMillis <= at }.maxByOrNull { it.timeMillis } ?: return null
        val refs = day.filter { it.timeMillis < latest.timeMillis && it.timeMillis >= latest.timeMillis - 30 * 86_400_000L }
            .map { it.stressIndex!! }
        return percentile(latest.stressIndex!!, refs, minRefs = 10)
    }
}
