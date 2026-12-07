package com.mywhoosh2garmin.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.model.SyncResult
import com.mywhoosh2garmin.model.UiState
import com.mywhoosh2garmin.processor.FitFileProcessor
import com.mywhoosh2garmin.repository.GarminRepository
import com.mywhoosh2garmin.repository.MyWhooshRepository
import com.mywhoosh2garmin.repository.TokenStorage
import com.mywhoosh2garmin.worker.SyncWorker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

    /** Download → fix → upload. Restituisce direttamente lo stato finale. */
    private suspend fun runSync(activity: MyWhooshActivity): UiState<SyncResult> {
        val download = myWhooshRepo.downloadFitFile(activity)
        val rawFit = download.getOrNull()
            ?: return UiState.Error("Download fallito: ${download.exceptionOrNull()?.message}")

        val processed = fitProcessor().process(rawFit, getApplication<Application>().cacheDir)
        val fix = processed.getOrNull()
        if (fix == null) {
            rawFit.delete()
            return UiState.Error("Elaborazione FIT fallita: ${processed.exceptionOrNull()?.message}")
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
