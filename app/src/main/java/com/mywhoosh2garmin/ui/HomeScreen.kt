package com.mywhoosh2garmin.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.model.SyncResult
import com.mywhoosh2garmin.model.UiState
import java.text.SimpleDateFormat
import java.util.*

val MyWhooshColor = Color(0xFF00B4D8)
val GarminColor   = Color(0xFF006D77)
val StravaColor   = Color(0xFFFC4C02)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    isMyWhooshConnected:  Boolean,
    isGarminConnected:    Boolean,
    garminAuthState:      UiState<Unit>,
    activitiesState:      UiState<List<MyWhooshActivity>>,
    syncState:            UiState<*>,
    onConnectMyWhoosh:    () -> Unit,
    onConnectGarmin:      () -> Unit,
    onDisconnectMyWhoosh: () -> Unit,
    onDisconnectGarmin:   () -> Unit,
    onLoadActivities:     () -> Unit,
    onSyncActivity:       (MyWhooshActivity) -> Unit,
    onSyncLatest:         () -> Unit,
    onDismissSyncResult:  () -> Unit,
    onDismissGarminError: () -> Unit,
    onToggleAutoSync:     (Boolean) -> Unit,
    autoSyncEnabled:      Boolean,
    rangeProgress:        String?,
    onSyncRange:          (fromEpochSec: Long, toEpochSec: Long) -> Unit,
    onOpenGarminStats:    () -> Unit,
    isStravaConnected:    Boolean,
    stravaAuthState:      UiState<Unit>,
    stravaClientId:       String?,
    onConnectStrava:      (clientId: String, clientSecret: String) -> Unit,
    onDisconnectStrava:   () -> Unit,
    onDismissStravaError: () -> Unit,
    onOpenTrainingLoad:   () -> Unit
) {
    var showStravaSetup by remember { mutableStateOf(false) }
    if (showStravaSetup) {
        StravaSetupDialog(
            initialClientId = stravaClientId.orEmpty(),
            onDismiss = { showStravaSetup = false },
            onConfirm = { id, secret ->
                showStravaSetup = false
                onConnectStrava(id, secret)
            }
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("MyWhoosh → Garmin") },
                actions = {
                    if (isGarminConnected) {
                        IconButton(onClick = onOpenGarminStats) {
                            Icon(Icons.Default.Insights, contentDescription = "Statistiche Garmin")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 16.dp)
        ) {

            // ── Connessioni ─────────────────────────────────────────────────
            item {
                Text("Sincronizzazione attività", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Da dove si prendono le attività e dove vengono caricate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                ConnectionCard(
                    name         = "MyWhoosh  ·  sorgente",
                    color        = MyWhooshColor,
                    isConnected  = isMyWhooshConnected,
                    onConnect    = onConnectMyWhoosh,
                    onDisconnect = onDisconnectMyWhoosh
                )
            }

            item {
                // Garmin: stato speciale durante token exchange
                when (garminAuthState) {
                    is UiState.Loading -> Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = GarminColor.copy(alpha = 0.12f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = GarminColor
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("Connessione a Garmin in corso...")
                        }
                    }

                    is UiState.Error -> {
                        ConnectionCard(
                            name         = "Garmin Connect  ·  destinazione",
                            color        = GarminColor,
                            isConnected  = false,
                            onConnect    = onConnectGarmin,
                            onDisconnect = onDisconnectGarmin
                        )
                        Spacer(Modifier.height(4.dp))
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    garminAuthState.message,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                TextButton(onClick = onDismissGarminError) { Text("OK") }
                            }
                        }
                    }

                    else -> ConnectionCard(
                        name         = "Garmin Connect  ·  destinazione",
                        color        = GarminColor,
                        isConnected  = isGarminConnected,
                        onConnect    = onConnectGarmin,
                        onDisconnect = onDisconnectGarmin
                    )
                }
            }

            // ── Info WebView login ──────────────────────────────────────────
            if (!isGarminConnected && garminAuthState !is UiState.Loading) {
                item {
                    Text(
                        "ℹ Il login Garmin apre il browser integrato — inserisci le tue credenziali normalmente.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }

            // ── Bottone sync ────────────────────────────────────────────────
            item { Spacer(Modifier.height(4.dp)) }

            item {
                val canSync = isMyWhooshConnected && isGarminConnected
                Button(
                    onClick  = onSyncLatest,
                    enabled  = canSync && syncState !is UiState.Loading,
                    modifier = Modifier.fillMaxWidth(),
                    colors   = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary
                    )
                ) {
                    if (syncState is UiState.Loading) {
                        CircularProgressIndicator(
                            modifier    = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color       = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Sincronizzazione...")
                    } else {
                        Icon(Icons.Default.Sync, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Sincronizza ultima attività")
                    }
                }

                if (!canSync) {
                    Text(
                        "Connetti entrambe le piattaforme per sincronizzare",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                    )
                }
            }

            // ── Auto-sync card ─────────────────────────────────────────────
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Sincronizzazione automatica",
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                if (autoSyncEnabled) "Attiva — controlla ogni 6 ore"
                                else "Non attiva",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (autoSyncEnabled) GarminColor
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked         = autoSyncEnabled,
                            onCheckedChange = onToggleAutoSync,
                            enabled         = isMyWhooshConnected && isGarminConnected,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor  = GarminColor,
                                checkedTrackColor  = GarminColor.copy(alpha = 0.4f)
                            )
                        )
                    }
                }
            }

            // ── Sync di un periodo ──────────────────────────────────────────
            item {
                var showPicker by remember { mutableStateOf(false) }
                val canSync = isMyWhooshConnected && isGarminConnected
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Sincronizza un periodo", fontWeight = FontWeight.Medium)
                        Text(
                            "Carica su Garmin tutte le attività MyWhoosh tra due date. Quelle già presenti vengono saltate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (rangeProgress != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(rangeProgress, style = MaterialTheme.typography.bodySmall, color = GarminColor)
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick  = { showPicker = true },
                            enabled  = canSync && syncState !is UiState.Loading,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Scegli il periodo…") }
                    }
                }
                if (showPicker) {
                    RangePickerDialog(
                        onDismiss = { showPicker = false },
                        onConfirm = { from, to ->
                            showPicker = false
                            onSyncRange(from, to)
                        }
                    )
                }
            }

            // ── Risultato sync ──────────────────────────────────────────────
            item {
                AnimatedVisibility(syncState is UiState.Success<*> || syncState is UiState.Error) {
                    val isSuccess = syncState is UiState.Success<*>
                    val message = when (syncState) {
                        is UiState.Success<*> ->
                            (syncState.data as? SyncResult)?.message ?: "✓ Sincronizzato"
                        is UiState.Error -> syncState.message
                        else -> ""
                    }
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSuccess)
                                MaterialTheme.colorScheme.primaryContainer
                            else
                                MaterialTheme.colorScheme.errorContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier          = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(message, modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = onDismissSyncResult) { Text("OK") }
                        }
                    }
                }
            }

            // ── Dati per le analisi ────────────────────────────────────────
            item {
                Spacer(Modifier.height(4.dp))
                Text("Dati per le analisi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Da dove si scaricano i dati di salute e allenamento (sola lettura)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                when (stravaAuthState) {
                    is UiState.Loading -> Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StravaColor.copy(alpha = 0.12f))
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = StravaColor)
                            Spacer(Modifier.width(12.dp))
                            Text("Connessione a Strava in corso...")
                        }
                    }
                    else -> ConnectionCard(
                        name         = "Strava  ·  bici e palestra",
                        color        = StravaColor,
                        isConnected  = isStravaConnected,
                        onConnect    = { showStravaSetup = true },
                        onDisconnect = onDisconnectStrava
                    )
                }
                if (stravaAuthState is UiState.Error) {
                    Spacer(Modifier.height(4.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stravaAuthState.message,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            TextButton(onClick = onDismissStravaError) { Text("OK") }
                        }
                    }
                }
            }

            item {
                Text(
                    "Garmin Connect: ${if (isGarminConnected) "collegato (salute, sonno, serie della palestra)" else "collega Garmin qui sopra per salute e serie della palestra"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onOpenGarminStats,
                        enabled = isGarminConnected,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Insights, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Salute")
                    }
                    OutlinedButton(
                        onClick = onOpenTrainingLoad,
                        enabled = isStravaConnected,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Insights, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Carico")
                    }
                }
            }

            // ── Lista attività ──────────────────────────────────────────────
            if (isMyWhooshConnected) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier          = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Attività recenti",
                            style        = MaterialTheme.typography.titleMedium,
                            fontWeight   = FontWeight.Bold,
                            modifier     = Modifier.weight(1f)
                        )
                        TextButton(onClick = onLoadActivities) { Text("Carica") }
                    }
                }

                when (activitiesState) {
                    is UiState.Loading -> item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    is UiState.Success -> items(activitiesState.data) { activity ->
                        ActivityCard(
                            activity          = activity,
                            isGarminConnected = isGarminConnected,
                            onSync            = { onSyncActivity(activity) },
                            isSyncing         = syncState is UiState.Loading
                        )
                    }
                    is UiState.Error -> item {
                        Text(
                            activitiesState.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    else -> {}
                }
            }
        }
    }
}

@Composable
fun ConnectionCard(
    name:        String,
    color:       Color,
    isConnected: Boolean,
    onConnect:   () -> Unit,
    onDisconnect:() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors   = CardDefaults.cardColors(
            containerColor = if (isConnected)
                color.copy(alpha = 0.12f)
            else
                MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier          = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold)
                Text(
                    if (isConnected) "● Connesso" else "○ Non connesso",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isConnected) color else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isConnected) {
                OutlinedButton(onClick = onDisconnect) { Text("Disconnetti") }
            } else {
                Button(
                    onClick = onConnect,
                    colors  = ButtonDefaults.buttonColors(containerColor = color)
                ) { Text("Connetti") }
            }
        }
    }
}

@Composable
fun ActivityCard(
    activity:         MyWhooshActivity,
    isGarminConnected:Boolean,
    onSync:           () -> Unit,
    isSyncing:        Boolean
) {
    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY) }
    val date       = remember(activity.startTime) { dateFormat.format(Date(activity.startTime * 1000)) }
    val durationMin = activity.durationSeconds / 60
    val distanceKm  = String.format("%.1f km", activity.distanceMeters / 1000.0)

    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier          = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(activity.name, fontWeight = FontWeight.Medium)
                Text(
                    "$date  •  ${durationMin}min  •  $distanceKm",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                activity.avgPowerWatts?.let {
                    Text(
                        "⚡ ${it}W  ${activity.avgHeartRate?.let { hr -> "❤ ${hr}bpm" } ?: ""}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (isGarminConnected) {
                IconButton(onClick = onSync, enabled = !isSyncing) {
                    Icon(Icons.Default.Sync, contentDescription = "Sincronizza", tint = GarminColor)
                }
            }
        }
    }
}

/** Selettore "da / a". Restituisce secondi epoch: inizio del primo giorno e fine dell'ultimo, ora locale. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePickerDialog(onDismiss: () -> Unit, onConfirm: (Long, Long) -> Unit) {
    val state = rememberDateRangePickerState(
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                utcTimeMillis <= System.currentTimeMillis()
        }
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val start = state.selectedStartDateMillis
                    if (start != null) {
                        val end = state.selectedEndDateMillis ?: start
                        onConfirm(localDayStartSec(start), localDayStartSec(end) + 24 * 3600 - 1)
                    }
                },
                enabled = state.selectedStartDateMillis != null
            ) { Text("Sincronizza") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    ) {
        DateRangePicker(
            state = state,
            modifier = Modifier.weight(1f),
            title = {
                Text(
                    "Periodo da sincronizzare",
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)
                )
            }
        )
    }
}

/** Il picker restituisce la mezzanotte UTC del giorno scelto: la si converte nello stesso giorno, ora locale. */
private fun localDayStartSec(utcDateMillis: Long): Long =
    java.time.Instant.ofEpochMilli(utcDateMillis)
        .atZone(java.time.ZoneOffset.UTC)
        .toLocalDate()
        .atStartOfDay(java.time.ZoneId.systemDefault())
        .toEpochSecond()

/** Client ID e Client Secret dell'app API Strava dell'utente (strava.com/settings/api). */
@Composable
private fun StravaSetupDialog(initialClientId: String, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var clientId by remember { mutableStateOf(initialClientId) }
    var secret by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Collega Strava") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Serve una tua app API Strava: su strava.com/settings/api creane una con " +
                        "\"Authorization Callback Domain\" = localhost, poi copia qui Client ID e Client Secret.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = clientId,
                    onValueChange = { clientId = it.filter { c -> c.isDigit() } },
                    label = { Text("Client ID") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it.trim() },
                    label = { Text(if (initialClientId.isBlank()) "Client Secret" else "Client Secret (vuoto = invariato)") },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(clientId, secret) },
                enabled = clientId.isNotBlank() && (secret.isNotBlank() || initialClientId.isNotBlank())
            ) { Text("Continua su Strava") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}
