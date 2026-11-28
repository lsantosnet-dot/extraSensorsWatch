package net.extrasensors.phone.stats

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Fase do sono (mesmos códigos do Health Connect). */
object SleepStage {
    const val UNKNOWN = 0
    const val AWAKE = 1
    const val SLEEPING = 2
    const val OUT_OF_BED = 3
    const val LIGHT = 4
    const val DEEP = 5
    const val REM = 6
    const val AWAKE_IN_BED = 7
}

data class StageSpan(val start: Long, val end: Long, val stage: Int)

/** Sessão de sono lida do Health Connect (o Samsung Health publica o sono medido pelo relógio). */
data class SleepSession(val start: Long, val end: Long, val stages: List<StageSpan>)

/** Uma noite, pela data em que você acordou. */
data class SleepNight(
    val date: LocalDate,
    val start: Long,
    val end: Long,
    val deepMs: Long,
    val lightMs: Long,
    val remMs: Long,
    val awakeMs: Long,
    val asleepMs: Long,
    /** Tempo dormindo / tempo na cama (%). */
    val efficiency: Int,
)

/** Pressão arterial medida no relógio (Samsung Health), lida do Health Connect. */
data class BpReading(val time: Long, val systolic: Double, val diastolic: Double)

/** Categorias da diretriz ESC/ESH 2018 (consultório). */
enum class BpCategory(val label: String) {
    OPTIMAL("Ótima"),
    NORMAL("Normal"),
    HIGH_NORMAL("Normal alta"),
    GRADE1("Hipertensão grau 1"),
    GRADE2("Hipertensão grau 2"),
    GRADE3("Hipertensão grau 3"),
    ISOLATED_SYSTOLIC("Hipertensão sistólica isolada"),
}

object HealthStats {
    private fun date(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()

    /**
     * Agrupa as sessões pela data do despertar (um cochilo à tarde conta no mesmo dia).
     * Sem fases detalhadas, todo o tempo da sessão conta como sono.
     */
    fun nights(sessions: List<SleepSession>, zone: ZoneId): List<SleepNight> =
        sessions.groupBy { date(it.end, zone) }.toSortedMap().map { (d, ss) ->
            var deep = 0L; var light = 0L; var rem = 0L; var awake = 0L; var other = 0L
            ss.forEach { s ->
                if (s.stages.isEmpty()) other += s.end - s.start
                s.stages.forEach { st ->
                    val dur = st.end - st.start
                    when (st.stage) {
                        SleepStage.DEEP -> deep += dur
                        SleepStage.LIGHT -> light += dur
                        SleepStage.REM -> rem += dur
                        SleepStage.AWAKE, SleepStage.AWAKE_IN_BED, SleepStage.OUT_OF_BED -> awake += dur
                        else -> other += dur
                    }
                }
            }
            val inBed = ss.sumOf { it.end - it.start }
            val asleep = deep + light + rem + other
            SleepNight(
                d, ss.minOf { it.start }, ss.maxOf { it.end }, deep, light + other, rem, awake, asleep,
                if (inBed > 0) (100.0 * asleep / inBed).toInt().coerceIn(0, 100) else 0,
            )
        }

    /** ESC/ESH 2018: vale a categoria mais alta entre sistólica e diastólica. */
    fun category(sys: Double, dia: Double): BpCategory {
        if (sys >= 140 && dia < 90) return BpCategory.ISOLATED_SYSTOLIC
        fun bySys() = when {
            sys >= 180 -> 5; sys >= 160 -> 4; sys >= 140 -> 3; sys >= 130 -> 2; sys >= 120 -> 1; else -> 0
        }
        fun byDia() = when {
            dia >= 110 -> 5; dia >= 100 -> 4; dia >= 90 -> 3; dia >= 85 -> 2; dia >= 80 -> 1; else -> 0
        }
        return when (maxOf(bySys(), byDia())) {
            0 -> BpCategory.OPTIMAL; 1 -> BpCategory.NORMAL; 2 -> BpCategory.HIGH_NORMAL
            3 -> BpCategory.GRADE1; 4 -> BpCategory.GRADE2; else -> BpCategory.GRADE3
        }
    }

    fun pulsePressure(r: BpReading) = r.systolic - r.diastolic

    /** Pressão arterial média: diastólica + 1/3 da pressão de pulso. */
    fun meanArterial(r: BpReading) = r.diastolic + (r.systolic - r.diastolic) / 3
}
