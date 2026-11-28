package net.extrasensors.phone

import net.extrasensors.phone.data.DayTagRow
import net.extrasensors.phone.data.HrvRow
import net.extrasensors.phone.stats.StressDaily
import net.extrasensors.shared.HrvContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class StressDailyTest {
    private val z = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 11, 28)
    private fun t(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(z).toInstant().toEpochMilli()
    private fun row(time: Long, rmssd: Double, ctx: Int, si: Double? = null) = HrvRow(time, rmssd, 60.0, 60, 60_000, ctx, stressIndex = si)

    @Test
    fun `recuperacao diaria usa a noite e ignora checagens diurnas`() {
        val d = today.minusDays(1)
        val rows = listOf(
            row(t(d, 2), 40.0, HrvContext.NIGHT), row(t(d, 3), 60.0, HrvContext.NIGHT), row(t(d, 4), 50.0, HrvContext.NIGHT),
            row(t(d, 15), 20.0, HrvContext.DAY, si = 14.0),
            row(t(today, 8), 44.0, HrvContext.MANUAL),
        )
        val daily = StressDaily.dailyRecovery(rows, z)
        assertEquals(50.0, daily[d]!!, 1e-9)
        assertEquals(44.0, daily[today]!!, 1e-9)
        val series = StressDaily.recoverySeries(rows, t(d, 0), t(today.plusDays(1), 0), z)
        assertEquals(2, series.size)
        assertEquals(1, StressDaily.stressSeries(rows, t(d, 0), t(today, 0)).size)
    }

    @Test
    fun `efeito das etiquetas na manha seguinte`() {
        // 10 dias: os 4 com "Álcool" têm recuperação de 30 ms na manhã seguinte; os outros, 50 ms.
        val rows = (0..10).map { i ->
            val d = today.minusDays(i.toLong())
            val alcoholBefore = i in listOf(1, 3, 5, 7)
            row(t(d, 3), if (alcoholBefore) 30.0 else 50.0, HrvContext.NIGHT)
        }
        val tags = listOf(2, 4, 6, 8).map { DayTagRow(today.minusDays(it.toLong()).toEpochDay(), "Álcool") }
        val eff = StressDaily.tagEffects(rows, tags, today, z).single()
        assertEquals("Álcool", eff.tag)
        assertEquals(-40, eff.changePct)
        assertEquals(4, eff.taggedDays)
    }

    @Test
    fun `etiqueta com poucos dias nao gera conclusao`() {
        val rows = (0..10).map { row(t(today.minusDays(it.toLong()), 3), 50.0, HrvContext.NIGHT) }
        val tags = listOf(DayTagRow(today.minusDays(2).toEpochDay(), "Viagem"))
        assertTrue(StressDaily.tagEffects(rows, tags, today, z).isEmpty())
    }

    @Test
    fun `hoje sem dados nao inventa`() {
        val s = StressDaily.today(emptyList(), today, z, t(today, 9))
        assertNull(s.hrvToday)
        assertNull(s.energyPct)
        assertNull(s.stressPct)
    }
}
