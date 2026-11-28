package net.extrasensors.watch.domain

import net.extrasensors.shared.DailyAdvice
import net.extrasensors.shared.HrvContext
import net.extrasensors.shared.HrvDaily
import net.extrasensors.shared.HrvMeasurement
import net.extrasensors.shared.HrvStats
import net.extrasensors.shared.HrvStatus
import net.extrasensors.watch.data.HrvEntity
import java.time.LocalDate
import java.time.ZoneId

/** Resumo de recuperação e estresse do dia, igual no relógio e na notificação da manhã. */
data class RecoverySummary(
    /** HRV noturna de hoje (mediana da noite), ou a medição manual mais recente de hoje. */
    val hrvToday: Double?,
    val fromNight: Boolean,
    val status: HrvStatus?,
    val energyPct: Int?,
    val stressPct: Int?,
    val lastStressIndex: Double?,
    val lastStressAt: Long?,
    val advice: String,
)

object Recovery {
    fun toShared(e: HrvEntity) = HrvMeasurement(
        e.timeMillis, e.rmssdMs, e.meanHr, e.beats, e.durationMs, e.context, e.sdnnMs, e.pnn50, e.stressIndex,
        edaPeaksPerMin = e.edaPeaksPerMin, edaMean = e.edaMean,
    )

    fun summarize(entities: List<HrvEntity>, today: LocalDate, zone: ZoneId, now: Long): RecoverySummary {
        val all = entities.map(::toShared)
        val nightly = HrvDaily.nightly(all, zone)
        val night = nightly[today]
        val manualToday = all.filter { it.context == HrvContext.MANUAL && java.time.Instant.ofEpochMilli(it.timeMillis).atZone(zone).toLocalDate() == today }
            .maxByOrNull { it.timeMillis }
        val (value, status) = when {
            night != null -> night to HrvDaily.nightlyBaseline(nightly, today, zone)?.status(night)
            manualToday != null -> manualToday.rmssdMs to HrvStats.baseline(all.filter { it.context == HrvContext.MANUAL }, manualToday.timeMillis)?.status(manualToday.rmssdMs)
            else -> null to null
        }
        val energy = HrvDaily.energy(nightly, today)
        val lastDay = all.filter { it.context == HrvContext.DAY && it.stressIndex != null }.maxByOrNull { it.timeMillis }
        return RecoverySummary(
            hrvToday = value,
            fromNight = night != null,
            status = status,
            energyPct = energy,
            stressPct = HrvDaily.stress(all, now),
            lastStressIndex = lastDay?.stressIndex,
            lastStressAt = lastDay?.timeMillis,
            advice = DailyAdvice.forRecovery(status, energy),
        )
    }
}
