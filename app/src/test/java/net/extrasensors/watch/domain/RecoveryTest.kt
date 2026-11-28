package net.extrasensors.watch.domain

import net.extrasensors.shared.HrvContext
import net.extrasensors.shared.HrvStatus
import net.extrasensors.watch.data.HrvEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RecoveryTest {
    private val z = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 11, 28)
    private fun t(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(z).toInstant().toEpochMilli()
    private fun e(time: Long, rmssd: Double, ctx: Int, si: Double? = null) =
        HrvEntity(timeMillis = time, rmssdMs = rmssd, meanHr = 60.0, beats = 60, durationMs = 60_000, context = ctx, stressIndex = si)

    @Test
    fun `noite baixa contra as 10 noites anteriores`() {
        val nights = (1..10).flatMap { d ->
            listOf(e(t(today.minusDays(d.toLong()), 2), 50.0 + d % 3, HrvContext.NIGHT), e(t(today.minusDays(d.toLong()), 4), 52.0 + d % 3, HrvContext.NIGHT))
        }
        val tonight = listOf(e(t(today, 2), 30.0, HrvContext.NIGHT), e(t(today, 4), 32.0, HrvContext.NIGHT))
        val s = Recovery.summarize(nights + tonight, today, z, t(today, 7))
        assertTrue(s.fromNight)
        assertEquals(31.0, s.hrvToday!!, 1e-9)
        assertEquals(HrvStatus.BELOW, s.status)
        assertEquals(0, s.energyPct)
        assertTrue(s.advice.startsWith("Recuperação baixa"))
    }

    @Test
    fun `sem noite usa a manual de hoje e sem dados nao inventa`() {
        val s = Recovery.summarize(listOf(e(t(today, 8), 45.0, HrvContext.MANUAL)), today, z, t(today, 9))
        assertFalse(s.fromNight)
        assertEquals(45.0, s.hrvToday!!, 1e-9)
        val empty = Recovery.summarize(emptyList(), today, z, t(today, 9))
        assertNull(empty.hrvToday)
        assertNull(empty.energyPct)
        assertNull(empty.stressPct)
    }

    @Test
    fun `estresse percentil das checagens diurnas`() {
        val day = (0 until 12).map { e(t(today.minusDays(1), 8) + it * 3_600_000L, 40.0, HrvContext.DAY, si = 8.0 + it) } +
            e(t(today, 10), 40.0, HrvContext.DAY, si = 7.5)
        val s = Recovery.summarize(day, today, z, t(today, 11))
        assertEquals(0, s.stressPct) // a mais recente é a mais calma do mês
        assertEquals(7.5, s.lastStressIndex!!, 1e-9)
    }
}
