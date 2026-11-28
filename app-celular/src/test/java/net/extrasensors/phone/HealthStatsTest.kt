package net.extrasensors.phone

import net.extrasensors.phone.stats.BpCategory
import net.extrasensors.phone.stats.BpReading
import net.extrasensors.phone.stats.HealthStats
import net.extrasensors.phone.stats.SleepSession
import net.extrasensors.phone.stats.SleepStage
import net.extrasensors.phone.stats.StageSpan
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class HealthStatsTest {
    private val z = ZoneId.of("America/Sao_Paulo")
    private val d = LocalDate.of(2026, 11, 28)
    private fun t(day: LocalDate, h: Int, m: Int = 0) = day.atTime(h, m).atZone(z).toInstant().toEpochMilli()
    private val min = 60_000L

    @Test
    fun `classificacao ESC ESH 2018`() {
        assertEquals(BpCategory.OPTIMAL, HealthStats.category(115.0, 75.0))
        assertEquals(BpCategory.NORMAL, HealthStats.category(125.0, 78.0))
        assertEquals(BpCategory.HIGH_NORMAL, HealthStats.category(118.0, 86.0)) // diastólica decide
        assertEquals(BpCategory.GRADE1, HealthStats.category(145.0, 92.0))
        assertEquals(BpCategory.GRADE2, HealthStats.category(150.0, 104.0))
        assertEquals(BpCategory.GRADE3, HealthStats.category(182.0, 112.0))
        assertEquals(BpCategory.ISOLATED_SYSTOLIC, HealthStats.category(150.0, 85.0))
    }

    @Test
    fun `pressao de pulso e media`() {
        val r = BpReading(0, 120.0, 80.0)
        assertEquals(40.0, HealthStats.pulsePressure(r), 1e-9)
        assertEquals(93.33, HealthStats.meanArterial(r), 0.01)
    }

    @Test
    fun `noite pela data do despertar com fases`() {
        val start = t(d.minusDays(1), 23)
        val stages = listOf(
            StageSpan(start, start + 60 * min, SleepStage.LIGHT),
            StageSpan(start + 60 * min, start + 150 * min, SleepStage.DEEP),
            StageSpan(start + 150 * min, start + 160 * min, SleepStage.AWAKE),
            StageSpan(start + 160 * min, start + 400 * min, SleepStage.REM),
        )
        val n = HealthStats.nights(listOf(SleepSession(start, start + 400 * min, stages)), z).single()
        assertEquals(d, n.date)
        assertEquals(90 * min, n.deepMs)
        assertEquals(390 * min, n.asleepMs)
        assertEquals(97, n.efficiency)
    }
}
