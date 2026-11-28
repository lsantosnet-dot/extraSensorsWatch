package net.extrasensors.phone.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import java.time.LocalDate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import net.extrasensors.phone.phoneGraph
import net.extrasensors.phone.stats.Preset
import net.extrasensors.phone.uv.LocationHelper
import net.extrasensors.shared.UvMath
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val g = phoneGraph
        setContent {
            AppTheme {
                val vm: PhoneViewModel = viewModel { PhoneViewModel(g) }
                Screen(vm)
            }
        }
    }
}

@Composable
private fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

// ---------------- Formatação pt-BR ----------------

private val ptBr: Locale = Locale.forLanguageTag("pt-BR")
private fun num(v: Double, decimals: Int): String {
    val sym = DecimalFormatSymbols(ptBr).apply { decimalSeparator = ','; groupingSeparator = '.' }
    return DecimalFormat(if (decimals > 0) "#,##0." + "0".repeat(decimals) else "#,##0", sym).format(v)
}

private fun duration(ms: Long): String {
    val min = ms / 60_000
    if (min < 60) return "$min min"
    val h = min / 60
    val m = min % 60
    return if (m == 0L) "$h h" else "$h h " + m.toString().padStart(2, '0')
}

private val dateTimeFmt = DateTimeFormatter.ofPattern("dd/MM HH:mm")
private val dayFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private fun whenText(t: Long, zone: ZoneId) =
    if (t <= 0) "nunca" else Instant.ofEpochMilli(t).atZone(zone).format(dateTimeFmt)

// ---------------- Tela ----------------

/** Ponto de entrada para os testes de renderização. */
@Composable
internal fun ScreenForTest(vm: PhoneViewModel) = Screen(vm)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Screen(vm: PhoneViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    val message by vm.message.collectAsStateWithLifecycle()

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.updateUv()
    }
    val bgLocationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) vm.updateUv()
    }
    LaunchedEffect(Unit) {
        vm.onOpen()
        if (!LocationHelper.permitted(context)) locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.message.value = null }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Sensores do relógio") }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sol") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Pele") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Estresse") })
                Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Sono") })
                Tab(selected = tab == 4, onClick = { tab = 4 }, text = { Text("Pressão") })
            }
            PeriodSelector(vm)
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tab) {
                    0 -> SunTab(vm)
                    1 -> SkinTab(vm)
                    2 -> StressTab(vm)
                    3 -> SleepTab(vm)
                    else -> PressureTab(vm)
                }
                StatusCard(
                    vm,
                    onUv = {
                        if (LocationHelper.permitted(context)) vm.updateUv()
                        else locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    },
                    onBackgroundLocation = {
                        // No Android 11+ o sistema abre a tela de permissão, onde se escolhe "Permitir o tempo todo".
                        bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    },
                    onExport = {
                        scope.launch {
                            val share = vm.exportCsv(context)
                            context.startActivity(Intent.createChooser(share, "Exportar dados"))
                        }
                    },
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodSelector(vm: PhoneViewModel) {
    val preset by vm.preset.collectAsStateWithLifecycle()
    val period by vm.period.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Preset.entries.forEach { p ->
            FilterChip(
                selected = preset == p,
                onClick = { if (p == Preset.CUSTOM) picking = true else vm.choose(p) },
                label = { Text(p.label) },
            )
        }
    }
    Text(
        if (period.hourly) period.firstDay.format(dayFmt)
        else "${period.firstDay.format(dayFmt)} a ${period.lastDay.format(dayFmt)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
    )
    if (picking) {
        val state = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null,
                    onClick = {
                        // O seletor devolve meia-noite UTC do dia escolhido.
                        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.of("UTC")).toLocalDate()
                        val s = day(state.selectedStartDateMillis!!)
                        val e = state.selectedEndDateMillis?.let(::day) ?: s
                        vm.custom(s, e)
                        picking = false
                    },
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancelar") } },
        ) {
            DateRangePicker(state = state, modifier = Modifier.height(500.dp), title = {
                Text("Escolha o período", Modifier.padding(start = 24.dp, top = 16.dp))
            })
        }
    }
}

@Composable
private fun StatCard(title: String, value: String, modifier: Modifier = Modifier, note: String? = null) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatGrid(cells: List<Triple<String, String, String?>>) {
    cells.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (t, v, n) -> StatCard(t, v, Modifier.weight(1f), n) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ChartCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun Legend(items: List<Pair<Color, String>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 4.dp)) {
        items.forEach { (c, t) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.size(10.dp).background(c, CircleShape))
                Spacer(Modifier.size(6.dp))
                Text(t, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 24.dp))
}

@Composable
private fun SunTab(vm: PhoneViewModel) {
    val ui by vm.sun.collectAsStateWithLifecycle()
    val period by vm.period.collectAsStateWithLifecycle()
    var selected by remember(period) { mutableStateOf<Int?>(null) }
    val u = ui ?: return
    val s = u.summary
    val med = net.extrasensors.shared.SkinType.II.medSed
    StatGrid(
        listOf(
            Triple("Tempo ao sol", duration(s.totalMs), null),
            Triple("Média por dia", duration(s.averagePerDayMs), null),
            Triple("Dose de UV", "${num(s.doseSed, 1)} SED", "pele tipo II avermelha com ~${num(med, 1)} SED"),
            Triple("Protetor aplicado", "${s.sunscreenCount}×", if (s.highUvDays > 0) "${s.highUvDays} dia(s) no sol com UV 8+" else null),
        )
    )
    ChartCard(if (period.hourly) "Minutos ao sol por hora e índice UV previsto" else "Minutos ao sol por dia e UV máximo previsto do dia") {
        if (!s.hasData) {
            Empty("Sem dados de sol neste período. Os dados chegam do relógio quando ele está conectado por Bluetooth.")
        } else {
            SunChart(u.points, period.hourly, vm.zone, selected) { selected = it }
            Legend(listOf(ChartColors.sun() to "Minutos ao sol", ChartColors.uv() to if (period.hourly) "UV previsto" else "UV máx. previsto"))
            selected?.let { i ->
                val p = u.points[i]
                val t = Instant.ofEpochMilli(p.start).atZone(vm.zone)
                val label = if (period.hourly) "${t.hour}h" else t.format(DateTimeFormatter.ofPattern("dd/MM"))
                // Distingue o UV enquanto você estava no sol (pela dose) da previsão do dia/hora.
                val exposed = p.exposureUv?.let { "UV no sol ~${num(it, 1)} (${UvMath.category(it)})" }
                val forecast = p.uv?.let {
                    (if (period.hourly) "UV previsto ${num(it, 1)}" else "máx. previsto do dia ${num(it, 1)}")
                }
                val parts = listOfNotNull("${duration(p.exposedMs)} ao sol", "${num(p.doseSed, 2)} SED", exposed, forecast)
                Text("$label: " + parts.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    Text(
        "Referências: a OMS recomenda proteção a partir do UV 3 e evitar o sol do meio do dia com UV 8 ou mais. " +
            "Reaplique o protetor a cada 2 h e depois de suar ou nadar (AAD/FDA). Doses são estimativas.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SkinTab(vm: PhoneViewModel) {
    val ui by vm.skin.collectAsStateWithLifecycle()
    val period by vm.period.collectAsStateWithLifecycle()
    var selected by remember(period) { mutableStateOf<Int?>(null) }
    val u = ui ?: return
    val s = u.summary
    StatGrid(
        listOf(
            Triple("Média", s?.let { "${num(it.mean, 1)} °C" } ?: "—", null),
            Triple("Leituras", s?.count?.toString() ?: "0", null),
            Triple("Mínima", s?.let { "${num(it.min, 1)} °C" } ?: "—", null),
            Triple("Máxima", s?.let { "${num(it.max, 1)} °C" } ?: "—", null),
        )
    )
    ChartCard(if (period.hourly) "Leituras de hoje" else "Média diária (faixa: mínima a máxima)") {
        if (u.points.isEmpty()) {
            Empty("Sem leituras de temperatura da pele neste período.")
        } else {
            SkinChart(u.points, period.hourly, period.from(vm.zone), period.to(vm.zone), vm.zone, s?.mean, selected) { selected = it }
            Legend(listOf(ChartColors.skin() to "Temperatura da pele (tracejado: média do período)"))
            selected?.let { i ->
                val p = u.points[i]
                val t = Instant.ofEpochMilli(p.start).atZone(vm.zone)
                val text = if (period.hourly) "${t.format(DateTimeFormatter.ofPattern("HH:mm"))}: ${num(p.mean, 1)} °C"
                else "${t.format(DateTimeFormatter.ofPattern("dd/MM"))}: média ${num(p.mean, 1)} °C " +
                    "(${num(p.min, 1)} a ${num(p.max, 1)}, ${p.count} leituras)"
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    Text(
        "Temperatura da pele do pulso, não temperatura corporal. Compare com a sua própria média.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun StressTab(vm: PhoneViewModel) {
    val ui by vm.stress.collectAsStateWithLifecycle()
    val period by vm.period.collectAsStateWithLifecycle()
    var selected by remember(period) { mutableStateOf<Int?>(null) }
    var session by remember(period) { mutableStateOf<Long?>(null) }
    val u = ui ?: return
    val s = u.hrvSummary
    TodayCard(vm)
    TagsCard(vm)
    WeeklyCard(vm)
    HowToCard()
    StatGrid(
        listOf(
            Triple("Recuperação (última)", s.last?.let { "${num(it.rmssdMs, 0)} ms" } ?: "—", s.last?.status?.label),
            Triple("Média no período", s.meanRmssd?.let { "${num(it, 0)} ms" } ?: "—", null),
            Triple("Checagens de estresse", "${u.stress.size}", u.stress.takeIf { it.isNotEmpty() }?.let { "índice médio ${num(it.map { p -> p.stressIndex }.average(), 1)}" }),
            Triple("Sessões de EDA", "${u.eda.size}", null),
        )
    )
    ChartCard("Recuperação: HRV da noite e sua faixa dos 7 dias anteriores") {
        if (u.hrv.isEmpty()) {
            Empty("Sem HRV neste período. Com o relógio no pulso à noite, o app mede sozinho entre 0h e 6h.")
        } else {
            HrvChart(u.hrv, period.from(vm.zone), period.to(vm.zone), vm.zone, selected) { selected = it }
            Legend(listOf(StressColors.hrv() to "RMSSD do dia (vazado: abaixo da faixa)"))
            selected?.let { i ->
                val p = u.hrv[i]
                val t = Instant.ofEpochMilli(p.timeMillis).atZone(vm.zone).format(DateTimeFormatter.ofPattern("dd/MM"))
                val band = if (p.low != null && p.high != null) " · faixa ${num(p.low, 0)}–${num(p.high, 0)} ms" else " · faixa em formação"
                Text("$t: ${num(p.rmssdMs, 0)} ms$band",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    var stressSel by remember(period) { mutableStateOf<Int?>(null) }
    ChartCard("Estresse ao longo do dia (checagens automáticas)") {
        if (u.stress.isEmpty()) {
            Empty("Sem checagens neste período. O relógio mede sozinho de hora em hora, das 7h às 23h, quando você está parado.")
        } else {
            StressDayChart(u.stress, period.from(vm.zone), period.to(vm.zone), period.hourly, vm.zone, stressSel) { stressSel = it }
            Legend(listOf(StressColors.eda() to "Índice de estresse (faixa clara: 7–12, típico em repouso)"))
            stressSel?.let { i ->
                val p = u.stress[i]
                val t = Instant.ofEpochMilli(p.row.timeMillis).atZone(vm.zone).format(dateTimeFmt)
                val pct = p.pct?.let { " · $it% (seu mês)" } ?: ""
                val eda = p.row.edaPeaksPerMin?.let { " · EDA ${num(it, 1)} picos/min" } ?: ""
                Text("$t: índice ${num(p.stressIndex, 1)}$pct · HRV ${num(p.row.rmssdMs, 0)} ms · ${num(p.row.meanHr, 0)} bpm$eda",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    val detail = stressSel?.let { u.stress.getOrNull(it)?.row } ?: u.measurements.lastOrNull { it.ibis != null }
    detail?.let { MeasurementDetail(it, vm) }
    TagEffectsCard(vm)
    ChartCard("Atividade eletrodérmica (EDA) por sessão") {
        if (u.eda.isEmpty()) {
            Empty("Sem sessões de EDA neste período. Inicie uma no relógio (tela Ativação) ou numa corrida.")
        } else {
            val chosen = u.eda.firstOrNull { it.startedAt == session } ?: u.eda.first()
            EdaChart(chosen.points, chosen.startedAt, chosen.startedAt + chosen.durationMs)
            Legend(listOf(StressColors.eda() to "Condutância (µS) · pontos embaixo: picos de ativação"))
            Spacer(Modifier.height(8.dp))
            u.eda.take(20).forEach { e ->
                val t = Instant.ofEpochMilli(e.startedAt).atZone(vm.zone).format(dateTimeFmt)
                val origin = if (e.source == 1) " · corrida" else ""
                val level = e.meanLevel?.let { " · ${num(it, 2)} µS" } ?: ""
                val peaks = e.peaksPerMin?.let { " · ${num(it, 1)} picos/min" } ?: ""
                TextButton(onClick = { session = e.startedAt }) {
                    Text(
                        "$t · ${duration(e.durationMs)}$level$peaks$origin",
                        fontWeight = if (e.startedAt == chosen.startedAt) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
    Text(
        "HRV: RMSSD de 1 min parado; compare com a sua faixa, não com outras pessoas. EDA muda com temperatura, " +
            "suor e aperto da pulseira. Não são diagnóstico.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun WeeklyCard(vm: PhoneViewModel) {
    val w by vm.weekly.collectAsStateWithLifecycle()
    val r = w ?: return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Resumo da semana (últimos 7 dias)", style = MaterialTheme.typography.titleSmall)
            val hrv = buildString {
                append("HRV: ${r.hrvCount} medição(ões)")
                r.meanRmssd?.let { append(" · média ${num(it, 0)} ms") }
                r.rmssdChange?.let { append(" (${if (it >= 0) "+" else "−"}${num(kotlin.math.abs(it) * 100, 0)}% vs. semana anterior)") }
                if (r.daysBelow > 0) append(" · ${r.daysBelow} dia(s) abaixo da faixa")
            }
            Text(hrv, style = MaterialTheme.typography.bodyMedium)
            val eda = buildString {
                append("EDA: ${r.edaSessions} sessão(ões)")
                r.edaPeaksPerMin?.let { append(" · ${num(it, 1)} picos/min") }
                r.edaReference?.let { append(" (seu habitual: ${num(it, 1)})") }
            }
            Text(eda, style = MaterialTheme.typography.bodyMedium)
            r.insights.forEach { i ->
                val color = when (i.tone) {
                    net.extrasensors.phone.stats.Tone.GOOD -> ChartColors.skin()
                    net.extrasensors.phone.stats.Tone.ATTENTION -> MaterialTheme.colorScheme.error
                    net.extrasensors.phone.stats.Tone.NEUTRAL -> MaterialTheme.colorScheme.onSurface
                    net.extrasensors.phone.stats.Tone.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Row(verticalAlignment = Alignment.Top) {
                    Spacer(Modifier.padding(top = 7.dp).size(8.dp).background(color, CircleShape))
                    Spacer(Modifier.size(8.dp))
                    Text(i.text, style = MaterialTheme.typography.bodyMedium, color = color)
                }
            }
        }
    }
}

/** Guia de uso: como medir e como interpretar HRV e EDA. Fica recolhido por padrão. */
@Composable
private fun HowToCard() {
    var open by rememberSaveable { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(12.dp)) {
            TextButton(onClick = { open = !open }) {
                Text(if (open) "Ocultar o guia" else "Como usar e analisar HRV e EDA")
            }
            if (open) {
                Guide("Regra de ouro", "Compare você com você mesmo. Os números variam muito entre pessoas e com a idade; o app sempre compara com o seu próprio histórico.")
                Guide(
                    "HRV: \"estou recuperado?\"",
                    "Mede a variação entre batimentos, controlada pelo lado do sistema nervoso que acalma o corpo. " +
                        "Escala de dias. Na faixa: normal para você. Acima: bem recuperado. Abaixo por 1 dia: pode ser só uma " +
                        "noite ruim. Abaixo por 2 ou 3 dias seguidos, ou média da semana caindo: carga acumulada (estresse, sono, " +
                        "treino pesado, álcool ou doença começando).",
                )
                Guide(
                    "Como medir a HRV",
                    "Todo dia no mesmo horário, de preferência ao acordar, antes de café e celular, sentado ou deitado, parado. " +
                        "O lembrete do relógio (padrão 7h) ajuda. Álcool na noite anterior e refeição pesada derrubam o valor.",
                )
                Guide(
                    "EDA: \"estou ativado agora?\"",
                    "Mede a condutância da pele, que sobe com o suor do lado acelerador do sistema nervoso. Escala de segundos a " +
                        "minutos. O número mais útil são os picos por minuto: em repouso, algo como 1 a 3 é comum. O nível (µS) " +
                        "também sobe com calor, suor do exercício e pulseira apertada. A EDA mede intensidade, não se é bom ou " +
                        "ruim: ansiedade e empolgação dão a mesma curva.",
                )
                Guide(
                    "Como usar a EDA",
                    "Grave 5 min sentado e tranquilo como base. Depois grave a situação que quer avaliar (reunião, trânsito, " +
                        "tarefa) e compare os picos por minuto. Para testar se algo acalma você, grave 5 min de respiração lenta " +
                        "(uns 6 por minuto) e veja se os picos caem.",
                )
                Guide(
                    "Juntando os dois",
                    "HRV na faixa e poucos picos: recuperado e calmo. HRV na faixa e muitos picos: situação intensa, mas o corpo " +
                        "dá conta. HRV baixa e poucos picos: cansaço ou sono ruim. HRV abaixo por dias e muitos picos com " +
                        "frequência: padrão de estresse acumulado, vale reduzir a carga.",
                )
                Guide(
                    "Como o resumo da semana decide",
                    "Recuperação baixa: 2 ou mais dias seguidos, ou 3 ou mais dias na semana, abaixo da sua faixa de HRV. " +
                        "Tendência: média de RMSSD 5% acima ou abaixo da semana anterior. Ativação alta: picos de EDA por minuto " +
                        "50% acima da sua mediana dos 30 dias anteriores. Duas a três semanas de dados já mostram o seu padrão.",
                )
                Guide(
                    "Limites",
                    "Acompanhamento pessoal, não diagnóstico. O sensor óptico no pulso é menos preciso que uma cinta no peito. " +
                        "Se a HRV ficar baixa por semanas, ou o estresse atrapalhar o sono e a rotina, procure um médico.",
                )
            }
        }
    }
}

@Composable
private fun Guide(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StatusCard(vm: PhoneViewModel, onUv: () -> Unit, onExport: () -> Unit, onBackgroundLocation: () -> Unit) {
    val st by vm.status.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val s = st
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Sincronização", style = MaterialTheme.typography.titleSmall)
            Text(
                if (s?.watchName != null) "Relógio conectado: ${s.watchName}" else "Relógio não conectado agora",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("Última sincronização: ${whenText(s?.lastSyncAt ?: 0, vm.zone)}", style = MaterialTheme.typography.bodyMedium)
            Text("Índice UV atualizado: ${whenText(s?.uvFetchedAt ?: 0, vm.zone)}", style = MaterialTheme.typography.bodyMedium)
            Text(
                s?.location?.let {
                    "Local (aprox.): ${num(it.first, 2)}, ${num(it.second, 2)} · obtido ${whenText(s.locationAt, vm.zone)}"
                } ?: "Local: sem permissão de localização (necessária para o UV)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            s?.uvError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (s != null && s.location != null && !s.backgroundLocation) {
                Text(
                    "O local só é atualizado com este app aberto. Em viagem, o UV pode ser de outra cidade.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onBackgroundLocation) { Text("Atualizar o local sozinho (permitir o tempo todo)") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = vm::syncNow, enabled = !busy) { Text("Sincronizar agora") }
                OutlinedButton(onClick = onUv, enabled = !busy) { Text("Atualizar UV") }
            }
            OutlinedButton(onClick = onExport) { Text("Exportar CSV") }
        }
    }
}

// ---------------- Estresse: hoje, etiquetas, detalhe e efeitos ----------------

@Composable
private fun TodayCard(vm: PhoneViewModel) {
    val t by vm.today.collectAsStateWithLifecycle()
    val s = t ?: return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Hoje", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    Text(s.energyPct?.let { "$it%" } ?: "—", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                    Text("energia", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column {
                    Text(s.stressPct?.let { "$it%" } ?: "—", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                    Text("estresse", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val hrv = s.hrvToday?.let {
                "HRV ${if (s.fromNight) "da noite" else "de hoje"}: ${num(it, 0)} ms" + (s.status?.let { st -> " · ${st.label.lowercase()}" } ?: "")
            } ?: "Sem HRV de hoje ainda: o relógio mede sozinho de madrugada."
            Text(hrv, style = MaterialTheme.typography.bodyMedium)
            s.lastStressAt?.let {
                Text("Última checagem de estresse: ${Instant.ofEpochMilli(it).atZone(vm.zone).format(dateTimeFmt)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.hrvToday != null) Text(s.advice, style = MaterialTheme.typography.bodyMedium)
            if (s.energyPct == null || s.stressPct == null) {
                Text("Energia e estresse são percentis pessoais: aparecem depois de 7 noites e 10 checagens.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsCard(vm: PhoneViewModel) {
    val tags by vm.recentTags.collectAsStateWithLifecycle()
    val today = LocalDate.now(vm.zone)
    var day by rememberSaveable { mutableIntStateOf(0) }
    val d = today.minusDays(day.toLong())
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp)) {
            Text("Etiquetas do dia", style = MaterialTheme.typography.titleSmall)
            Text("Marque o que aconteceu; o app mostra o efeito na sua recuperação da manhã seguinte.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                FilterChip(selected = day == 0, onClick = { day = 0 }, label = { Text("Hoje") })
                FilterChip(selected = day == 1, onClick = { day = 1 }, label = { Text("Ontem") })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                net.extrasensors.phone.stats.StressDaily.TAGS.forEach { tag ->
                    val on = tags.any { it.epochDay == d.toEpochDay() && it.tag == tag }
                    FilterChip(selected = on, onClick = { vm.toggleTag(d, tag, !on) }, label = { Text(tag) })
                }
            }
        }
    }
}

@Composable
private fun MeasurementDetail(row: net.extrasensors.phone.data.HrvRow, vm: PhoneViewModel) {
    val ibis = row.ibiList()
    if (ibis.size < 10) return
    val kind = when (row.context) { 1 -> "noturna"; 2 -> "checagem de estresse"; else -> "manual" }
    ChartCard("Detalhe da medição · ${Instant.ofEpochMilli(row.timeMillis).atZone(vm.zone).format(dateTimeFmt)} ($kind)") {
        Text(
            listOfNotNull(
                "RMSSD ${num(row.rmssdMs, 0)} ms",
                row.sdnnMs?.let { "SDNN ${num(it, 0)} ms" },
                row.pnn50?.let { "pNN50 ${num(it, 0)}%" },
                row.stressIndex?.let { "índice de estresse ${num(it, 1)}" },
                "${num(row.meanHr, 0)} bpm",
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text("Intervalos entre batimentos", style = MaterialTheme.typography.labelMedium)
        Tachogram(ibis)
        Text("Histograma (faixas de 50 ms)", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
        IbiHistogram(ibis)
        Text("Histograma concentrado numa faixa estreita = pouca variação = mais ativação (índice de estresse maior).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TagEffectsCard(vm: PhoneViewModel) {
    val effects by vm.tagEffects.collectAsStateWithLifecycle()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Efeito das etiquetas na recuperação (90 dias)", style = MaterialTheme.typography.titleSmall)
            if (effects.isEmpty()) {
                Text("Ainda sem dados suficientes: cada etiqueta precisa de 3 dias marcados e 3 sem marcar, com HRV na manhã seguinte.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            effects.forEach { e ->
                val color = if (e.changePct < -5) MaterialTheme.colorScheme.error else if (e.changePct > 5) ChartColors.skin() else MaterialTheme.colorScheme.onSurface
                Text("${e.tag}: ${if (e.changePct >= 0) "+" else "−"}${kotlin.math.abs(e.changePct)}% na HRV da manhã seguinte (${e.taggedDays} dias)",
                    style = MaterialTheme.typography.bodyMedium, color = color)
            }
        }
    }
}

// ---------------- Sono e pressão (Health Connect) ----------------

/** Pede acesso ao Health Connect ou explica como ligar; mostra [content] quando há permissão. */
@Composable
private fun HealthGate(vm: PhoneViewModel, what: String, content: @Composable (HealthUi) -> Unit) {
    val h by vm.health.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract(),
    ) { vm.refreshHealth() }
    val lifecycleState by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val resumed = lifecycleState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    LaunchedEffect(resumed) { if (resumed) vm.refreshHealth() }
    val u = h ?: return
    when {
        u.status == net.extrasensors.phone.health.HealthConnect.Status.UNAVAILABLE ->
            Empty("Health Connect indisponível neste celular.")
        u.status == net.extrasensors.phone.health.HealthConnect.Status.NEEDS_UPDATE ->
            Empty("Atualize o Health Connect pela Play Store para ver $what.")
        !u.granted -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ver $what do Samsung Health", style = MaterialTheme.typography.titleSmall)
                Text(
                    "O app lê (só lê) do Health Connect o sono, a pressão arterial e a FC de repouso que o Samsung Health mede " +
                        "no relógio. No Samsung Health, ative a sincronização: Configurações › Health Connect › permitir que o " +
                        "Samsung Health grave sono, pressão arterial e frequência cardíaca.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = { launcher.launch(net.extrasensors.phone.health.HealthConnect.PERMISSIONS) }) {
                    Text("Permitir acesso ao Health Connect")
                }
            }
        }
        u.error != null -> Empty(u.error)
        else -> content(u)
    }
}

@Composable
private fun SleepTab(vm: PhoneViewModel) {
    var selected by remember { mutableStateOf<Int?>(null) }
    HealthGate(vm, "o sono") { u ->
        val n = u.nights
        if (n.isEmpty()) {
            Empty("Sem noites de sono no período. Durma com o relógio e confira a sincronização do Samsung Health com o Health Connect.")
            return@HealthGate
        }
        val rhr = u.restingHr.map { it.second }
        StatGrid(
            listOf(
                Triple("Sono médio", duration(n.map { it.asleepMs }.average().toLong()), "${n.size} noite(s)"),
                Triple("Eficiência média", "${n.map { it.efficiency }.average().toInt()}%", "dormindo / na cama"),
                Triple("Profundo médio", duration(n.map { it.deepMs }.average().toLong()), null),
                Triple("REM médio", duration(n.map { it.remMs }.average().toLong()), null),
                Triple("FC de repouso", rhr.takeIf { it.isNotEmpty() }?.let { "${it.average().toInt()} bpm" } ?: "—", null),
            )
        )
        ChartCard("Sono por noite (data do despertar)") {
            SleepChart(n, selected) { selected = it }
            Legend(listOf(HealthColors.Deep to "Profundo", HealthColors.Light to "Leve", HealthColors.Rem to "REM", HealthColors.Awake to "Acordado"))
            selected?.let { i ->
                val x = n[i]
                val hrv = u.recovery[x.date]?.let { " · HRV da manhã ${num(it, 0)} ms" } ?: ""
                Text(
                    "${x.date.format(DateTimeFormatter.ofPattern("dd/MM"))}: ${duration(x.asleepMs)} dormindo " +
                        "(profundo ${duration(x.deepMs)}, REM ${duration(x.remMs)}, acordado ${duration(x.awakeMs)}) · " +
                        "eficiência ${x.efficiency}%$hrv",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        Text(
            "O sono é o que mais mexe na HRV da manhã: toque numa noite para ver as duas juntas. Fases vêm do Samsung Health.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PressureTab(vm: PhoneViewModel) {
    HealthGate(vm, "a pressão") { u ->
        val r = u.bp
        if (r.isEmpty()) {
            Empty("Sem medições de pressão nos últimos 90 dias. As medições do relógio (Samsung Health) aparecem aqui se ele as publicar no Health Connect.")
            return@HealthGate
        }
        val last = r.last()
        val cat = net.extrasensors.phone.stats.HealthStats.category(last.systolic, last.diastolic)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Última medição · ${Instant.ofEpochMilli(last.time).atZone(vm.zone).format(dateTimeFmt)}", style = MaterialTheme.typography.titleSmall)
                Text("${num(last.systolic, 0)} / ${num(last.diastolic, 0)} mmHg", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                Text(cat.label, style = MaterialTheme.typography.titleMedium,
                    color = if (cat.ordinal >= net.extrasensors.phone.stats.BpCategory.GRADE1.ordinal) MaterialTheme.colorScheme.error else ChartColors.skin())
                Text(
                    "Pressão de pulso ${num(net.extrasensors.phone.stats.HealthStats.pulsePressure(last), 0)} mmHg · " +
                        "pressão média ${num(net.extrasensors.phone.stats.HealthStats.meanArterial(last), 0)} mmHg",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        val avg = net.extrasensors.phone.stats.BpReading(0, r.map { it.systolic }.average(), r.map { it.diastolic }.average())
        StatGrid(
            listOf(
                Triple("Média (90 dias)", "${num(avg.systolic, 0)}/${num(avg.diastolic, 0)}",
                    net.extrasensors.phone.stats.HealthStats.category(avg.systolic, avg.diastolic).label),
                Triple("Medições", "${r.size}", null),
            )
        )
        ChartCard("Pressão arterial (90 dias) · tracejado: 140/90") {
            BpChart(r, vm.zone)
            Legend(listOf(HealthColors.Sys to "Sistólica", HealthColors.Dia to "Diastólica"))
        }
        r.takeLast(10).reversed().forEach {
            val c = net.extrasensors.phone.stats.HealthStats.category(it.systolic, it.diastolic)
            Text("${Instant.ofEpochMilli(it.time).atZone(vm.zone).format(dateTimeFmt)}: ${num(it.systolic, 0)}/${num(it.diastolic, 0)} · ${c.label}",
                style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            "Classificação da diretriz ESC/ESH 2018 (vale a categoria mais alta entre sistólica e diastólica). A medição do " +
                "relógio depende da calibração mensal com aparelho de braço e não substitui a medição clínica. Em dúvida, procure um médico.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
