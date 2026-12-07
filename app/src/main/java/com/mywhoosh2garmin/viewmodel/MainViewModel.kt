package com.mywhoosh2garmin.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.model.SyncResult
import com.mywhoosh2garmin.model.UiState
import com.mywhoosh2garmin.processor.FitFileProcessor
import com.mywhoosh2garmin.repository.GarminRepository
import com.mywhoosh2garmin.repository.GarminStatsRepository
import com.mywhoosh2garmin.repository.StravaRepository
import com.mywhoosh2garmin.analysis.TrainingLoad
import com.mywhoosh2garmin.repository.GarminSummary
import com.mywhoosh2garmin.repository.MyWhooshRepository
import com.mywhoosh2garmin.repository.TokenStorage
import com.mywhoosh2garmin.worker.SyncWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val myWhooshRepo = MyWhooshRepository(application)
    private val garminRepo   = GarminRepository(application)
    private fun fitProcessor() = FitFileProcessor(spoofGarminDevice = storage.spoofGarminDevice)
    private val storage      = TokenStorage(application)

    // ── Stato connessione (osservabile: la UI si aggiorna a login/logout) ─────

    private val _isMyWhooshConnected = MutableStateFlow(myWhooshRepo.isLoggedIn)
    val isMyWhooshConnected: StateFlow<Boolean> = _isMyWhooshConnected.asStateFlow()

    private val _isGarminConnected = MutableStateFlow(garminRepo.isLoggedIn)
    val isGarminConnected: StateFlow<Boolean> = _isGarminConnected.asStateFlow()

    /**
     * Rilegge lo stato dalle preferenze. Va chiamato in onResume: il Worker in background
     * può aver cancellato il token Garmin (sessione scaduta) mentre l'app era chiusa.
     */
    fun refreshConnectionState() {
        _isMyWhooshConnected.value = myWhooshRepo.isLoggedIn
        _isGarminConnected.value   = garminRepo.isLoggedIn
        _isStravaConnected.value   = stravaRepo.isLoggedIn
    }

    // ── UI state ──────────────────────────────────────────────────────────────

    private val _myWhooshLoginState = MutableStateFlow<UiState<Unit>>(UiState.Idle)
    val myWhooshLoginState: StateFlow<UiState<Unit>> = _myWhooshLoginState.asStateFlow()

    private val _garminAuthState = MutableStateFlow<UiState<Unit>>(UiState.Idle)
    val garminAuthState: StateFlow<UiState<Unit>> = _garminAuthState.asStateFlow()

    private val _activitiesState = MutableStateFlow<UiState<List<MyWhooshActivity>>>(UiState.Idle)
    val activitiesState: StateFlow<UiState<List<MyWhooshActivity>>> = _activitiesState.asStateFlow()

    private val _syncState = MutableStateFlow<UiState<SyncResult>>(UiState.Idle)
    val syncState: StateFlow<UiState<SyncResult>> = _syncState.asStateFlow()

    private val _autoSyncEnabled = MutableStateFlow(storage.autoSyncEnabled)
    val autoSyncEnabled: StateFlow<Boolean> = _autoSyncEnabled.asStateFlow()

    // ── Statistiche Garmin ────────────────────────────────────────────────────

    private val statsRepo = GarminStatsRepository(application)

    private val _garminStats = MutableStateFlow<UiState<GarminSummary>>(UiState.Idle)
    val garminStats: StateFlow<UiState<GarminSummary>> = _garminStats.asStateFlow()

    fun loadGarminStats() {
        if (_garminStats.value is UiState.Loading) return
        viewModelScope.launch {
            _garminStats.value = UiState.Loading
            val result = statsRepo.loadSummary()
            _garminStats.value = result.fold(
                onSuccess = { UiState.Success(it) },
                onFailure = { UiState.Error(it.message ?: "Errore statistiche Garmin") }
            )
            _isGarminConnected.value = garminRepo.isLoggedIn
        }
    }

    // ── Strava ────────────────────────────────────────────────────────────────

    private val stravaRepo = StravaRepository(application)

    private val _isStravaConnected = MutableStateFlow(stravaRepo.isLoggedIn)
    val isStravaConnected: StateFlow<Boolean> = _isStravaConnected.asStateFlow()

    private val _stravaAuthState = MutableStateFlow<UiState<Unit>>(UiState.Idle)
    val stravaAuthState: StateFlow<UiState<Unit>> = _stravaAuthState.asStateFlow()

    val stravaClientId: String? get() = stravaRepo.clientId

    /** Salva le credenziali dell'app API Strava e restituisce l'URL da aprire nel browser. */
    fun prepareStravaLogin(clientId: String, clientSecret: String): String {
        _stravaAuthState.value = UiState.Idle
        return stravaRepo.prepareLogin(clientId, clientSecret)
    }

    /** Ritorno dal browser: code (successo) o error. */
    fun completeStravaLogin(code: String?, error: String?) {
        if (code.isNullOrBlank()) {
            _stravaAuthState.value = UiState.Error(
                if (error == "access_denied") "Autorizzazione Strava annullata" else "Login Strava non riuscito${error?.let { ": $it" } ?: ""}"
            )
            return
        }
        viewModelScope.launch {
            _stravaAuthState.value = UiState.Loading
            val r = stravaRepo.exchangeCode(code)
            _stravaAuthState.value = r.fold({ UiState.Success(Unit) }, { UiState.Error(it.message ?: "Login Strava non riuscito") })
            _isStravaConnected.value = stravaRepo.isLoggedIn
        }
    }

    fun logoutStrava() {
        stravaRepo.logout()
        _isStravaConnected.value = false
        _trainingLoad.value = UiState.Idle
    }

    fun resetStravaAuthError() { _stravaAuthState.value = UiState.Idle }

    // ── Carico allenamento (Strava + serie palestra Garmin) ───────────────────

    private val _trainingLoad = MutableStateFlow<UiState<TrainingLoad.Report>>(UiState.Idle)
    val trainingLoad: StateFlow<UiState<TrainingLoad.Report>> = _trainingLoad.asStateFlow()

    fun loadTrainingLoad() {
        if (_trainingLoad.value is UiState.Loading) return
        viewModelScope.launch {
            _trainingLoad.value = UiState.Loading
            val today = java.time.LocalDate.now()
            val since = today.with(java.time.DayOfWeek.MONDAY).minusWeeks(9).minusDays(28)
            val acts = stravaRepo.activitiesSince(since)
            val list = acts.getOrNull()
            if (list == null) {
                _trainingLoad.value = UiState.Error(acts.exceptionOrNull()?.message ?: "Errore Strava")
                _isStravaConnected.value = stravaRepo.isLoggedIn
                return@launch
            }
            val details = if (garminRepo.isLoggedIn) statsRepo.loadStrengthDetails(since) else emptyList()
            val report = withContext(Dispatchers.Default) {
                TrainingLoad.compute(list.mapNotNull { StravaRepository.toLoadActivity(it) }, details, today)
            }
            _trainingLoad.value = UiState.Success(report)
        }
    }

    // ── MyWhoosh auth ─────────────────────────────────────────────────────────

    fun loginMyWhoosh(email: String, password: String) {
        viewModelScope.launch {
            _myWhooshLoginState.value = UiState.Loading
            val result = myWhooshRepo.login(email, password)
            if (result.isSuccess) {
                _isMyWhooshConnected.value = true
                _myWhooshLoginState.value = UiState.Success(Unit)
            } else {
                _myWhooshLoginState.value =
                    UiState.Error(result.exceptionOrNull()?.message ?: "Errore sconosciuto")
            }
        }
    }

    /** Da chiamare quando la schermata di login ha gestito l'esito (evita Success/Error "appiccicati"). */
    fun resetMyWhooshLoginState() {
        _myWhooshLoginState.value = UiState.Idle
    }

    fun logoutMyWhoosh() {
        myWhooshRepo.logout()
        _isMyWhooshConnected.value = false
        _myWhooshLoginState.value  = UiState.Idle
        _activitiesState.value     = UiState.Idle
    }

    // ── Garmin auth (WebView) ─────────────────────────────────────────────────

    fun onGarminServiceTicketReceived(serviceTicket: String) {
        viewModelScope.launch {
            _garminAuthState.value = UiState.Loading
            val result = garminRepo.exchangeServiceTicket(serviceTicket)
            if (result.isSuccess) {
                _isGarminConnected.value = true
                _garminAuthState.value   = UiState.Success(Unit)
            } else {
                _garminAuthState.value =
                    UiState.Error(result.exceptionOrNull()?.message ?: "Scambio ticket fallito")
            }
        }
    }

    fun onGarminLoginCancelled(reason: String? = null) {
        _garminAuthState.value = UiState.Error(reason ?: "Login Garmin annullato")
    }

    fun logoutGarmin() {
        garminRepo.logout()
        _isGarminConnected.value = false
        _garminAuthState.value   = UiState.Idle
    }

    fun resetGarminAuthError() {
        if (_garminAuthState.value is UiState.Error) _garminAuthState.value = UiState.Idle
    }

    // ── Auto-sync ─────────────────────────────────────────────────────────────

    fun setAutoSync(enabled: Boolean) {
        val context = getApplication<Application>()
        storage.autoSyncEnabled = enabled
        _autoSyncEnabled.value  = enabled
        if (enabled) SyncWorker.schedule(context) else SyncWorker.cancel(context)
    }

    // ── Attività ──────────────────────────────────────────────────────────────

    fun loadActivities() {
        viewModelScope.launch {
            _activitiesState.value = UiState.Loading
            val result = myWhooshRepo.getRecentActivities()
            _activitiesState.value = if (result.isSuccess) {
                UiState.Success(result.getOrNull() ?: emptyList())
            } else {
                UiState.Error(result.exceptionOrNull()?.message ?: "Errore caricamento")
            }
        }
    }

    // ── Sync manuale ──────────────────────────────────────────────────────────
    // NB: la sync manuale NON sposta lastSyncedActivityId: quel puntatore è del Worker.
    // Se l'attività esiste già su Garmin, il Worker riceve 409 e lo gestisce come duplicato.

    fun syncActivity(activity: MyWhooshActivity) {
        viewModelScope.launch {
            _syncState.value = UiState.Loading
            _syncState.value = runSync(activity)
        }
    }

    fun syncLatestActivity() {
        viewModelScope.launch {
            _syncState.value = UiState.Loading
            val result = myWhooshRepo.getRecentActivities(pageSize = 5)
            val latest = result.getOrNull()?.firstOrNull() // già ordinata: la più recente è la prima
            _syncState.value = when {
                result.isFailure -> UiState.Error(result.exceptionOrNull()?.message ?: "Errore")
                latest == null   -> UiState.Error("Nessuna attività trovata su MyWhoosh")
                else             -> runSync(latest)
            }
        }
    }

    // ── Sync di un periodo ────────────────────────────────────────────────────

    /** Avanzamento della sync di un periodo ("3/12: nome attività"), null se non in corso. */
    private val _rangeProgress = MutableStateFlow<String?>(null)
    val rangeProgress: StateFlow<String?> = _rangeProgress.asStateFlow()

    /**
     * Carica su Garmin tutte le attività MyWhoosh con inizio tra [fromEpochSec] e [toEpochSec],
     * dalla più vecchia. Quelle già presenti (409) vengono saltate. Non sposta il puntatore della sync automatica.
     */
    fun syncRange(fromEpochSec: Long, toEpochSec: Long) {
        viewModelScope.launch {
            _syncState.value = UiState.Loading
            _rangeProgress.value = "Ricerca attività su MyWhoosh…"

            val found = myWhooshRepo.getActivitiesSince(fromEpochSec)
            val all = found.getOrNull()
            if (all == null) {
                _rangeProgress.value = null
                _syncState.value = UiState.Error(found.exceptionOrNull()?.message ?: "Errore lista attività")
                return@launch
            }
            val inRange = all.filter { it.startTime in fromEpochSec..toEpochSec }.sortedBy { it.startTime }
            if (inRange.isEmpty()) {
                _rangeProgress.value = null
                val oldest = all.minOfOrNull { it.startTime }
                _syncState.value = UiState.Error(
                    if (oldest != null && oldest > toEpochSec)
                        "Nessuna attività nel periodo: MyWhoosh ha restituito solo attività più recenti"
                    else "Nessuna attività MyWhoosh nel periodo scelto"
                )
                return@launch
            }

            var ok = 0
            var duplicates = 0
            val errors = mutableListOf<String>()
            for ((i, activity) in inRange.withIndex()) {
                _rangeProgress.value = "${i + 1}/${inRange.size}: ${activity.name}"
                when (val r = runSync(activity)) {
                    is UiState.Success -> ok++
                    is UiState.Error ->
                        if (r.message == GarminRepository.DUPLICATE_MESSAGE) duplicates++
                        else errors += "${activity.name}: ${r.message}"
                    else -> {}
                }
                if (!garminRepo.isLoggedIn) { // sessione Garmin scaduta: inutile continuare
                    _isGarminConnected.value = false
                    errors += "Sessione Garmin scaduta: rifai il login e riprova"
                    break
                }
            }
            _rangeProgress.value = null

            val summary = buildString {
                append("$ok di ${inRange.size} attività caricate su Garmin")
                if (duplicates > 0) append(", $duplicates già presenti")
                if (errors.isNotEmpty()) append("\nErrori:\n" + errors.joinToString("\n"))
            }
            _syncState.value = if (errors.isEmpty())
                UiState.Success(SyncResult(success = true, message = "✓ $summary"))
            else UiState.Error(summary)
        }
    }

    /** Download → fix → upload. Restituisce direttamente lo stato finale. */
    private suspend fun runSync(activity: MyWhooshActivity): UiState<SyncResult> {
        val download = myWhooshRepo.downloadFitFile(activity)
        val rawFit = download.getOrNull()
            ?: return UiState.Error("Download fallito: ${download.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }}")

        val processed = withContext(Dispatchers.IO) {
            fitProcessor().process(rawFit, getApplication<Application>().cacheDir)
        }
        val fix = processed.getOrNull()
        if (fix == null) {
            rawFit.delete()
            return UiState.Error("Elaborazione FIT fallita: ${processed.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }}")
        }

        val upload = garminRepo.uploadFitFile(fix.outputFile)
        rawFit.delete()
        fix.outputFile.delete()

        return if (upload.isSuccess) {
            UiState.Success(
                SyncResult(
                    success      = true,
                    message      = "✓ Sincronizzato su Garmin Connect (ID: ${upload.getOrNull()})",
                    activityName = activity.name
                )
            )
        } else {
            UiState.Error(upload.exceptionOrNull()?.message ?: "Upload fallito")
        }
    }

    fun resetSyncState() { _syncState.value = UiState.Idle }
}
