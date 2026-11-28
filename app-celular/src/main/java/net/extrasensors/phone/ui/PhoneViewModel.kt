package net.extrasensors.phone.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.extrasensors.phone.PhoneGraph
import net.extrasensors.phone.stats.Period
import net.extrasensors.phone.stats.Preset
import net.extrasensors.phone.stats.SkinPoint
import net.extrasensors.phone.stats.SkinSummary
import net.extrasensors.phone.stats.Stats
import net.extrasensors.phone.stats.SunPoint
import net.extrasensors.phone.stats.SunSummary
import net.extrasensors.phone.sync.PhoneSync
import net.extrasensors.phone.uv.LocationHelper
import net.extrasensors.phone.uv.UvRepository
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class SunUi(val points: List<SunPoint>, val summary: SunSummary)
data class SkinUi(val points: List<SkinPoint>, val summary: SkinSummary?)
data class StressUi(
    /** Recuperação diária (HRV noturna ou manual) com a faixa pessoal. */
    val hrv: List<net.extrasensors.phone.stats.HrvPoint>,
    val hrvSummary: net.extrasensors.phone.stats.HrvSummary,
    /** Checagens automáticas diurnas (índice de estresse e EDA). */
    val stress: List<net.extrasensors.phone.stats.StressPoint>,
    /** Todas as medições do período, para o detalhe (tacograma e histograma). */
    val measurements: List<net.extrasensors.phone.data.HrvRow>,
    val eda: List<net.extrasensors.phone.stats.EdaSessionSummary>,
)
data class HealthUi(
    val status: net.extrasensors.phone.health.HealthConnect.Status,
    val granted: Boolean,
    val nights: List<net.extrasensors.phone.stats.SleepNight> = emptyList(),
    val bp: List<net.extrasensors.phone.stats.BpReading> = emptyList(),
    val restingHr: List<Pair<Long, Long>> = emptyList(),
    /** Recuperação (HRV) da manhã de cada data, para cruzar com o sono. */
    val recovery: Map<LocalDate, Double> = emptyMap(),
    val error: String? = null,
)

data class StatusUi(
    val watchName: String?,
    val lastSyncAt: Long,
    val uvFetchedAt: Long,
    val uvError: String?,
    val location: Pair<Double, Double>?,
    val locationAt: Long,
    val backgroundLocation: Boolean,
)

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneViewModel(private val g: PhoneGraph) : ViewModel() {
    val zone: ZoneId = ZoneId.systemDefault()
    private fun today() = LocalDate.now(zone)

    val preset = MutableStateFlow(Preset.WEEK)
    val period = MutableStateFlow(Period.of(Preset.WEEK, today()))
    val message = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    fun choose(p: Preset) {
        preset.value = p
        if (p != Preset.CUSTOM) period.value = Period.of(p, today())
    }

    fun custom(first: LocalDate, last: LocalDate) {
        preset.value = Preset.CUSTOM
        period.value = Period(minOf(first, last), maxOf(first, last))
    }

    private val dao = g.db.dao()

    val sun: StateFlow<SunUi?> = period.flatMapLatest { p ->
        val from = p.from(zone)
        val to = p.to(zone)
        combine(
            dao.buckets(from, to),
            dao.days(p.firstDay.toEpochDay(), p.lastDay.toEpochDay()),
            dao.uv(from, to),
            dao.sunscreen(from, to),
        ) { b, d, uv, apps ->
            val points = Stats.sunSeries(p, b, d, uv, zone)
            SunUi(points, Stats.sunSummary(points, p, apps.size, today()))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val skin: StateFlow<SkinUi?> = period.flatMapLatest { p ->
        dao.skin(p.from(zone), p.to(zone)).map { r -> SkinUi(Stats.skinSeries(p, r, zone), Stats.skinSummary(r)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val stress: StateFlow<StressUi?> = period.flatMapLatest { p ->
        val from = p.from(zone)
        val to = p.to(zone)
        combine(
            dao.hrv(from - 31 * 86_400_000L, to),
            dao.edaSessions(from, to),
            dao.edaPointsForSessions(from, to),
        ) { h, s, pts ->
            val series = net.extrasensors.phone.stats.StressDaily.recoverySeries(h, from, to, zone)
            StressUi(
                series,
                net.extrasensors.phone.stats.StressStats.hrvSummary(series),
                net.extrasensors.phone.stats.StressDaily.stressSeries(h, from, to),
                h.filter { it.timeMillis in from until to },
                net.extrasensors.phone.stats.StressStats.edaSessions(s, pts, System.currentTimeMillis()),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Sono, pressão e FC de repouso do Health Connect no período. */
    val health = MutableStateFlow<HealthUi?>(null)

    fun refreshHealth() {
        viewModelScope.launch {
            val ctx = g.context
            val st = net.extrasensors.phone.health.HealthConnect.status(ctx)
            if (st != net.extrasensors.phone.health.HealthConnect.Status.AVAILABLE) {
                health.value = HealthUi(st, false); return@launch
            }
            val granted = runCatching { net.extrasensors.phone.health.HealthConnect.granted(ctx) }.getOrDefault(emptySet())
            if (!granted.containsAll(net.extrasensors.phone.health.HealthConnect.PERMISSIONS)) {
                health.value = HealthUi(st, false); return@launch
            }
            val p = period.value
            // Sono: começa na véspera do primeiro dia, para pegar a noite que termina nele.
            val from = p.from(zone) - 86_400_000L
            val to = p.to(zone)
            health.value = try {
                val sessions = net.extrasensors.phone.health.HealthConnect.sleep(ctx, from, to)
                val nights = net.extrasensors.phone.stats.HealthStats.nights(sessions, zone)
                    .filter { it.date in p.firstDay..p.lastDay }
                val hrv = dao.hrvSince(p.from(zone) - 86_400_000L)
                HealthUi(
                    st, true, nights,
                    net.extrasensors.phone.health.HealthConnect.bloodPressure(ctx, p.from(zone) - 90 * 86_400_000L, to),
                    net.extrasensors.phone.health.HealthConnect.restingHr(ctx, p.from(zone), to),
                    net.extrasensors.phone.stats.StressDaily.dailyRecovery(hrv, zone),
                )
            } catch (t: Throwable) {
                HealthUi(st, true, error = "Falha ao ler o Health Connect: ${t.message}")
            }
        }
    }

    init {
        viewModelScope.launch { period.collect { refreshHealth() } }
    }

    /** Hoje: energia, estresse e conselho (independe do filtro de período). */
    val today: StateFlow<net.extrasensors.phone.stats.TodayStress?> = run {
        val now = System.currentTimeMillis()
        dao.hrv(now - 45 * 86_400_000L, now + 86_400_000L).map {
            net.extrasensors.phone.stats.StressDaily.today(it, today(), zone, System.currentTimeMillis())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** Etiquetas de hoje e de ontem. */
    val recentTags: StateFlow<List<net.extrasensors.phone.data.DayTagRow>> =
        dao.tagsSince(today().minusDays(1).toEpochDay()).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun toggleTag(day: LocalDate, tag: String, on: Boolean) {
        viewModelScope.launch {
            val row = net.extrasensors.phone.data.DayTagRow(day.toEpochDay(), tag)
            if (on) dao.addTag(row) else dao.removeTag(row)
        }
    }

    /** Efeito de cada etiqueta na recuperação da manhã seguinte (90 dias). */
    val tagEffects: StateFlow<List<net.extrasensors.phone.stats.TagEffect>> = run {
        val now = System.currentTimeMillis()
        combine(dao.hrv(now - 100 * 86_400_000L, now + 86_400_000L), dao.tagsSince(today().minusDays(100).toEpochDay())) { h, t ->
            net.extrasensors.phone.stats.StressDaily.tagEffects(h, t, today(), zone)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    /** Resumo dos últimos 7 dias (independe do filtro de período). */
    val weekly: StateFlow<net.extrasensors.phone.stats.WeeklyReport?> = run {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        combine(
            dao.hrv(now - 45 * day, now + day),
            dao.edaSessions(now - 45 * day, now + day),
            dao.edaPointsForSessions(now - 45 * day, now + day),
        ) { h, s, pts ->
            net.extrasensors.phone.stats.WeeklyStress.compute(
                h, net.extrasensors.phone.stats.StressStats.edaSessions(s, pts, System.currentTimeMillis()), today(), zone,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    private val nodeTicker = flow {
        while (true) {
            emit(PhoneSync.connectedWatches(g.context).firstOrNull()?.displayName)
            delay(30_000)
        }
    }

    val status: StateFlow<StatusUi?> = combine(g.prefs.changes, nodeTicker) { _, node ->
        StatusUi(
            node, g.prefs.lastSyncAt, g.prefs.uvFetchedAt, g.prefs.uvError, g.prefs.location,
            g.prefs.locationAt, LocationHelper.backgroundPermitted(g.context),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Ao abrir o app: processa pendências, pede dados ao relógio e atualiza o UV se preciso. */
    fun onOpen() {
        viewModelScope.launch {
            PhoneSync.processExisting(g.context)
            runCatching { PhoneSync.requestSync(g.context) }
            if (LocationHelper.permitted(g.context)) {
                LocationHelper.refresh(g.context)
                if (System.currentTimeMillis() - g.prefs.uvFetchedAt > 60 * 60_000L) UvRepository.update(g.context)
            }
            if (period.value.lastDay != today() && preset.value != Preset.CUSTOM) choose(preset.value)
        }
    }

    fun syncNow() = action {
        PhoneSync.processExisting(g.context)
        val n = runCatching { PhoneSync.requestSync(g.context) }.getOrDefault(0)
        if (n == 0) "Relógio não conectado. Os dados chegam sozinhos quando ele se conectar."
        else "Pedido enviado ao relógio."
    }

    fun updateUv() = action {
        LocationHelper.refresh(g.context)
        UvRepository.update(g.context) ?: "Índice UV atualizado e enviado ao relógio."
    }

    private fun action(block: suspend () -> String) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            message.value = try { block() } finally { busy.value = false }
        }
    }

    /** Gera os CSVs (todo o histórico) e devolve o Intent de compartilhamento. */
    suspend fun exportCsv(context: Context): Intent {
        val dir = File(context.cacheDir, "export").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        fun iso(t: Long) = Instant.ofEpochMilli(t).atZone(zone).toLocalDateTime().toString()
        fun num(v: Double) = "%.3f".format(java.util.Locale.US, v)
        val files = listOf(
            File(dir, "sol_blocos_5min.csv").apply {
                writeText("inicio,minutos_ao_sol,dose_sed,uv_max\n" + dao.allBuckets().joinToString("") {
                    "${iso(it.bucketStart)},${num(it.exposedMs / 60_000.0)},${num(it.doseSed)},${it.maxUv?.let(::num) ?: ""}\n"
                })
            },
            File(dir, "sol_dias.csv").apply {
                writeText("dia,minutos_ao_sol\n" + dao.allDays().joinToString("") {
                    "${LocalDate.ofEpochDay(it.epochDay)},${num(it.totalMs / 60_000.0)}\n"
                })
            },
            File(dir, "protetor.csv").apply {
                writeText("aplicado_em\n" + dao.allSunscreen().joinToString("") { iso(it.timeMillis) + "\n" })
            },
            File(dir, "pele.csv").apply {
                writeText("horario,celsius\n" + dao.allSkin().joinToString("") { "${iso(it.timeMillis)},${num(it.celsius)}\n" })
            },
            File(dir, "hrv.csv").apply {
                writeText("horario,tipo,rmssd_ms,sdnn_ms,pnn50,indice_estresse,fc_media_bpm,batimentos,duracao_s,eda_picos_min,eda_media_us\n" +
                    dao.allHrv().joinToString("") {
                        val tipo = when (it.context) { 1 -> "noturna"; 2 -> "estresse"; else -> "manual" }
                        "${iso(it.timeMillis)},$tipo,${num(it.rmssdMs)},${it.sdnnMs?.let(::num) ?: ""},${it.pnn50?.let(::num) ?: ""}," +
                            "${it.stressIndex?.let(::num) ?: ""},${num(it.meanHr)},${it.beats},${it.durationMs / 1000}," +
                            "${it.edaPeaksPerMin?.let(::num) ?: ""},${it.edaMean?.let(::num) ?: ""}\n"
                    })
            },
            File(dir, "etiquetas.csv").apply {
                writeText("dia,etiqueta\n" + dao.allTags().joinToString("") { "${LocalDate.ofEpochDay(it.epochDay)},${it.tag}\n" })
            },
            File(dir, "eda_sessoes.csv").apply {
                writeText("inicio,fim,origem\n" + dao.allEdaSessions().joinToString("") {
                    "${iso(it.startedAt)},${it.endedAt?.let(::iso) ?: ""},${if (it.source == 1) "corrida" else "manual"}\n"
                })
            },
            File(dir, "eda_10s.csv").apply {
                writeText("horario,inicio_sessao,media_us,min_us,max_us,picos\n" + dao.allEdaPoints().joinToString("") {
                    "${iso(it.timeMillis)},${iso(it.sessionStart)},${num(it.mean)},${num(it.min)},${num(it.max)},${it.peaks}\n"
                })
            },
            File(dir, "uv_previsao.csv").apply {
                writeText("hora,indice_uv\n" + dao.uvSince(0).joinToString("") { "${iso(it.hourStart)},${num(it.uvi)}\n" })
            },
        )
        val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "${context.packageName}.export", it) })
        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/csv"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
