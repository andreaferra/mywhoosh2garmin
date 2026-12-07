package com.mywhoosh2garmin.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mywhoosh2garmin.model.UiState
import com.mywhoosh2garmin.repository.GarminActivitySummary
import com.mywhoosh2garmin.repository.GarminSummary
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Riassunto salute e sport da Garmin Connect. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GarminStatsScreen(
    state: UiState<GarminSummary>,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Statistiche Garmin") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
                actions = {
                    IconButton(onClick = onRefresh, enabled = state !is UiState.Loading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Aggiorna")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (state) {
                is UiState.Loading, is UiState.Idle ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center), color = GarminColor)
                is UiState.Error ->
                    Column(
                        Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(state.message, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRefresh) { Text("Riprova") }
                    }
                is UiState.Success -> StatsContent(state.data)
            }
        }
    }
}

@Composable
private fun StatsContent(s: GarminSummary) {
    val dateFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN)
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        item {
            Text(
                s.date.format(dateFmt).replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        section("Oggi", listOf(
            "Passi" to s.steps?.let { steps -> s.stepGoal?.let { "%,d / %,d".format(Locale.ITALIAN, steps, it) } ?: "%,d".format(Locale.ITALIAN, steps) },
            "Calorie" to s.totalCalories?.let { tot -> s.activeCalories?.let { "$tot kcal ($it attive)" } ?: "$tot kcal" },
            "FC a riposo" to s.restingHr?.let { "$it bpm" },
            "Stress medio" to s.avgStress?.let { "$it" },
            "Body Battery" to s.bodyBatteryNow?.let { now ->
                if (s.bodyBatteryHigh != null && s.bodyBatteryLow != null) "$now (max ${s.bodyBatteryHigh}, min ${s.bodyBatteryLow})" else "$now"
            },
            "Minuti intensi" to s.intensityMinutes?.let { "$it min" },
            "Distanza" to s.distanceM?.let { km(it) }
        ))

        section("Sonno", listOf(
            "Durata" to s.sleepSeconds?.let { duration(it.toDouble()) },
            "Punteggio" to s.sleepScore?.let { "$it / 100" }
        ))

        section("Recupero", listOf(
            "HRV notte" to s.hrvLastNight?.let { "$it ms" },
            "HRV media 7 gg" to s.hrvWeekly?.let { "$it ms" },
            "Stato HRV" to s.hrvStatus?.let { hrvStatus(it) },
            "Prontezza" to s.readinessScore?.let { score -> s.readinessLevel?.let { "$score (${readinessLevel(it)})" } ?: "$score" }
        ))

        section("Forma", listOf(
            "VO2max" to s.vo2Max?.let { "%.1f".format(Locale.ITALIAN, it) },
            "VO2max bici" to s.vo2MaxCycling?.let { "%.1f".format(Locale.ITALIAN, it) },
            "Stato allenamento" to s.trainingStatus,
            "Carico acuto / cronico" to s.acuteLoad?.let { acute -> s.chronicLoad?.let { "$acute / $it" } ?: "$acute" },
            "Equilibrio carico" to s.loadRatioStatus?.let { loadRatio(it) }
        ))

        val week = s.week
        section("Ultimi 7 giorni", listOf(
            "Attività" to "${week.size}",
            "Tempo" to week.mapNotNull { it.durationSec }.takeIf { it.isNotEmpty() }?.let { duration(it.sum()) },
            "Distanza" to week.mapNotNull { it.distanceM }.takeIf { it.isNotEmpty() }?.let { km(it.sum()) },
            "Carico allenamento" to week.mapNotNull { it.trainingLoad }.takeIf { it.isNotEmpty() }?.let { "%.0f".format(it.sum()) }
        ))

        if (s.recent.isNotEmpty()) {
            item {
                Text("Attività recenti", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            items(s.recent) { RecentActivityRow(it) }
        }

        item {
            Text(
                "Dati letti da Garmin Connect. Le voci che il tuo dispositivo non registra non vengono mostrate.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Sezione con le sole righe che hanno un valore; nascosta se vuota. */
private fun androidx.compose.foundation.lazy.LazyListScope.section(title: String, rows: List<Pair<String, String?>>) {
    val visible = rows.filter { it.second != null }
    if (visible.isEmpty()) return
    item {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = GarminColor)
                visible.forEach { (label, value) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        Text(value!!, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentActivityRow(a: GarminActivitySummary) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(a.name, fontWeight = FontWeight.Medium, maxLines = 1)
            val details = listOfNotNull(
                a.startLocal.takeIf { it.length >= 16 }?.let { it.substring(8, 10) + "/" + it.substring(5, 7) + " " + it.substring(11, 16) },
                a.durationSec?.let { duration(it) },
                a.distanceM?.takeIf { it > 0 }?.let { km(it) },
                a.trainingLoad?.let { "carico %.0f".format(it) },
                a.aerobicEffect?.let { "TE %.1f".format(Locale.ITALIAN, it) }
            )
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ── Formattazione ────────────────────────────────────────────────────────────

private fun km(m: Double) = "%.1f km".format(Locale.ITALIAN, m / 1000)

private fun duration(sec: Double): String {
    val total = sec.toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    return if (h > 0) "${h} h ${m} min" else "${m} min"
}

private fun hrvStatus(s: String) = when (s.uppercase()) {
    "BALANCED" -> "Bilanciato"
    "UNBALANCED" -> "Sbilanciato"
    "LOW" -> "Basso"
    "POOR" -> "Scarso"
    else -> s
}

private fun readinessLevel(s: String) = when (s.uppercase()) {
    "PRIME" -> "ottima"
    "HIGH" -> "alta"
    "MODERATE" -> "moderata"
    "LOW" -> "bassa"
    "POOR" -> "scarsa"
    else -> s.lowercase()
}

private fun loadRatio(s: String) = when (s.uppercase()) {
    "OPTIMAL" -> "Ottimale"
    "HIGH" -> "Alto"
    "VERY_HIGH" -> "Molto alto"
    "LOW" -> "Basso"
    else -> s
}
