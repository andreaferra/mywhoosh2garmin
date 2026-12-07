package com.mywhoosh2garmin.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mywhoosh2garmin.analysis.TrainingLoad
import com.mywhoosh2garmin.model.UiState
import java.time.format.DateTimeFormatter
import java.util.Locale

private val BikeColor = StravaColor
private val GymColor = GarminColor
private val LegsColor = Color(0xFF7B61FF)
private val dm = DateTimeFormatter.ofPattern("d/M")

/** Carico misto bici + palestra: grafici e valori. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainingLoadScreen(
    state: UiState<TrainingLoad.Report>,
    garminConnected: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Carico allenamento") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro") }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = state !is UiState.Loading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Aggiorna")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (state) {
                is UiState.Loading, is UiState.Idle -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(color = BikeColor)
                    Spacer(Modifier.height(8.dp))
                    Text("Lettura attività Strava e serie Garmin…", style = MaterialTheme.typography.bodySmall)
                }
                is UiState.Error -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(state.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onRefresh) { Text("Riprova") }
                }
                is UiState.Success -> Content(state.data, garminConnected)
            }
        }
    }
}

@Composable
private fun Content(r: TrainingLoad.Report, garminConnected: Boolean) {
    val lastFull = r.weeks.lastOrNull { !it.partial } ?: r.weeks.lastOrNull()
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        // ── Valori principali ──
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile("Rapporto 7/28 gg", r.acwr?.let { "%.2f".format(Locale.ITALIAN, it) } ?: "—", acwrNote(r.acwr), Modifier.weight(1f))
                Tile("Solo gambe", r.acwrLegs?.let { "%.2f".format(Locale.ITALIAN, it) } ?: "—", acwrNote(r.acwrLegs), Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile("Monotonia 7 gg", r.monotony?.let { "%.2f".format(Locale.ITALIAN, it) } ?: "—",
                    r.monotony?.let { if (it < 1.5) "varia bene" else if (it < 2) "poco varia" else "troppo uniforme" } ?: "", Modifier.weight(1f))
                Tile("Strain 7 gg", r.strain?.let { "%.0f".format(it) } ?: "—", "carico × monotonia", Modifier.weight(1f))
            }
        }
        if (lastFull != null) item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile("Peso palestra", lastFull.gymShareMixed?.let { "%.0f%%".format(it) } ?: "—",
                    "solo Relative Effort: ${lastFull.gymShareRelativeEffort?.let { "%.0f%%".format(it) } ?: "—"}", Modifier.weight(1f))
                Tile("Settimana ${lastFull.start.format(dm)}", "%.0f".format(lastFull.total),
                    "riposo ${lastFull.restDays} g · gambe di fila max ${lastFull.maxConsecutiveLegDays}", Modifier.weight(1f))
            }
        }

        // ── Grafico carico settimanale ──
        item {
            ChartCard("Carico settimanale") {
                Legend(listOf("Bici" to BikeColor, "Palestra" to GymColor))
                StackedBars(r.weeks)
                WeekLabels(r.weeks.map { it.start.format(dm) + if (it.partial) "*" else "" })
            }
        }

        // ── Grafico rapporto 7/28 ──
        item {
            ChartCard("Rapporto 7/28 giorni (zona 0,8–1,3)") {
                Legend(listOf("Totale" to BikeColor, "Gambe" to LegsColor))
                AcwrChart(r.acwrHistory.map { it.second }, r.acwrLegsHistory.map { it.second })
                WeekLabels(r.acwrHistory.map { it.first.format(dm) })
            }
        }

        // ── Tabella settimane ──
        item {
            ChartCard("Settimane") {
                TableRow(listOf("Sett.", "Bici h", "Pal. h", "Misto", "Gambe", "Riposo", "Gambe fila"), header = true)
                r.weeks.reversed().forEach { w ->
                    TableRow(listOf(
                        w.start.format(dm) + if (w.partial) "*" else "",
                        "%.1f".format(Locale.ITALIAN, w.bikeHours),
                        "%.1f".format(Locale.ITALIAN, w.gymHours),
                        "%.0f".format(w.total),
                        "%.0f".format(w.legLoad),
                        "${w.restDays}",
                        "${w.maxConsecutiveLegDays}"
                    ))
                }
                Text("* settimana in corso", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ── Palestra: kg sollevati ──
        if (r.tonnage.isNotEmpty()) item {
            ChartCard("Palestra: kg per seduta (ultime 4 sett. vs 4 prima)") {
                r.tonnage.forEach { t ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(t.type.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            listOfNotNull(
                                t.previousAvgKg?.let { "%,.0f".format(Locale.ITALIAN, it) },
                                t.recentAvgKg?.let { "%,.0f kg".format(Locale.ITALIAN, it) }
                            ).joinToString(" → ") + (t.changePct?.let { "  (%+.0f%%)".format(it) } ?: ""),
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // ── Bici: uscite lunghe ──
        if (r.longRides.isNotEmpty()) item {
            ChartCard("Uscite lunghe (>2 h): Relative Effort per ora") {
                Bars(r.longRides.map { it.rePerHour }, BikeColor)
                WeekLabels(r.longRides.map { it.date.format(dm) })
                r.longRides.forEach {
                    Text("${it.date.format(dm)}  ${"%.0f".format(it.rePerHour)}/h  ·  ${"%.1f".format(Locale.ITALIAN, it.kmh)} km/h",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("A parità di velocità, un valore che sale indica più fatica (o freddo, percorso diverso).",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // ── Metodo ──
        item {
            Text(
                buildString {
                    append("Bici: Relative Effort di Strava. Palestra: minuti × sforzo stimato ÷ 4 ")
                    append("(gambe intensa 7, gambe moderata/mista 6, parte alta 5), perché il Relative Effort la sottostima. ")
                    append("Serie e kg da Garmin per ${r.gymWithDetail} sedute su ${r.gymSessions}.")
                    if (!garminConnected) append(" Collega Garmin per distinguere gambe e parte alta.")
                    if (r.bikeEstimated > 0) append(" ${r.bikeEstimated} uscite senza Relative Effort: stimato dalla durata.")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun acwrNote(v: Double?): String = when {
    v == null -> "dati insufficienti"
    v < 0.8 -> "sotto: stai scaricando"
    v <= 1.3 -> "zona ottimale"
    v <= 1.5 -> "alto: attenzione"
    else -> "troppo alto: rischio"
}

// ── Componenti ───────────────────────────────────────────────────────────────

@Composable
private fun Tile(title: String, value: String, note: String, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ChartCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun Legend(items: List<Pair<String, Color>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Spacer(Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun WeekLabels(labels: List<String>) {
    Row(Modifier.fillMaxWidth()) {
        labels.forEach {
            Text(it, Modifier.weight(1f), fontSize = 9.sp, textAlign = TextAlign.Center, maxLines = 1,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Barre impilate bici (sotto) + palestra (sopra), una per settimana. */
@Composable
private fun StackedBars(weeks: List<TrainingLoad.Week>) {
    val max = (weeks.maxOfOrNull { it.total } ?: 0.0).coerceAtLeast(1.0)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(160.dp)) {
        val slot = size.width / weeks.size
        val barW = slot * 0.6f
        for (f in listOf(0.25f, 0.5f, 0.75f)) drawLine(grid, Offset(0f, size.height * f), Offset(size.width, size.height * f), 1f)
        weeks.forEachIndexed { i, w ->
            val x = i * slot + (slot - barW) / 2
            val bikeH = (w.bikeLoad / max * size.height).toFloat()
            val gymH = (w.gymLoad / max * size.height).toFloat()
            drawRect(BikeColor, Offset(x, size.height - bikeH), Size(barW, bikeH))
            drawRect(GymColor, Offset(x, size.height - bikeH - gymH), Size(barW, gymH))
        }
    }
    Text("Massimo: ${"%.0f".format(max)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Bars(values: List<Double>, color: Color) {
    val max = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val slot = size.width / values.size
        val barW = slot * 0.5f
        values.forEachIndexed { i, v ->
            val h = (v / max * size.height).toFloat()
            drawRect(color, Offset(i * slot + (slot - barW) / 2, size.height - h), Size(barW, h))
        }
    }
}

/** Linee del rapporto 7/28 con la fascia 0,8–1,3 evidenziata. */
@Composable
private fun AcwrChart(total: List<Double>, legs: List<Double>) {
    val band = Color(0xFF2E7D32).copy(alpha = 0.12f)
    val ref = MaterialTheme.colorScheme.outline
    val top = maxOf(1.6, (total + legs).maxOrNull() ?: 0.0)
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        fun y(v: Double) = (size.height * (1 - v / top)).toFloat()
        drawRect(band, Offset(0f, y(1.3)), Size(size.width, y(0.8) - y(1.3)))
        drawLine(ref, Offset(0f, y(1.0)), Offset(size.width, y(1.0)), 1f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        fun series(values: List<Double>, color: Color) {
            if (values.isEmpty()) return
            val slot = size.width / values.size
            val pts = values.mapIndexed { i, v -> Offset(i * slot + slot / 2, y(v)) }
            for (i in 1 until pts.size) drawLine(color, pts[i - 1], pts[i], 4f)
            pts.forEach { drawCircle(color, 6f, it) ; drawCircle(Color.White, 2.5f, it) }
        }
        series(legs, LegsColor)
        series(total, BikeColor)
        drawRect(ref, Offset.Zero, size, style = Stroke(1f))
    }
}

@Composable
private fun TableRow(cells: List<String>, header: Boolean = false) {
    Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { i, c ->
            Text(
                c,
                Modifier.weight(if (i == 0) 1.2f else 1f),
                fontSize = 11.sp,
                fontWeight = if (header) FontWeight.Bold else FontWeight.Normal,
                textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                maxLines = 1
            )
        }
    }
}
