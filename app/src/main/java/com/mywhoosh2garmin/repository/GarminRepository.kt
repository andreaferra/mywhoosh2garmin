package com.mywhoosh2garmin.repository

import android.content.Context
import android.util.Base64
import com.mywhoosh2garmin.network.GARMIN_DI_CLIENT_IDS
import com.mywhoosh2garmin.network.GarminDiTokenResponse
import com.mywhoosh2garmin.network.RetrofitClient
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

/**
 * Autenticazione Garmin Connect (login in WebView + token DI) e upload FIT.
 *
 * Flusso:
 * 1. [UI] GarminWebViewLoginActivity → l'utente fa login → restituisce il serviceTicketId
 * 2. [qui] exchangeServiceTicket() → POST diauth.garmin.com → DI Bearer token
 * 3. [qui] uploadFitFile() → POST connectapi.garmin.com con il Bearer token
 *
 * Il service ticket scade in pochi secondi: lo scambio va fatto subito.
 */
class GarminRepository(private val context: Context) {

    private val diAuthApi = RetrofitClient.garminDiAuthApi
    private val uploadApi = RetrofitClient.garminUploadApi
    private val storage   = TokenStorage(context)

    // ── Auth: service ticket → DI Bearer token ───────────────────────────────

    suspend fun exchangeServiceTicket(serviceTicket: String): Result<Unit> {
        var lastError = "Scambio ticket fallito"

        // Prova i client ID in ordine: i 4xx indicano un client ID non accettato.
        for (clientId in GARMIN_DI_CLIENT_IDS) {
            try {
                val response = diAuthApi.exchangeServiceTicket(
                    basicAuth     = buildBasicAuth(clientId),
                    clientId      = clientId,
                    serviceTicket = serviceTicket
                )
                if (response.isSuccessful) {
                    return if (saveTokens(response.body(), clientId)) {
                        Result.success(Unit)
                    } else {
                        Result.failure(Exception("Token DI non ricevuto da Garmin"))
                    }
                }
                val err = response.errorBody()?.string()?.take(200)
                lastError = "Scambio ticket fallito (${response.code()}): $err"
                if (response.code() !in 400..499) break // errore server/rete: inutile cambiare client ID
            } catch (e: Exception) {
                return Result.failure(Exception("Errore scambio ticket: ${e.message ?: e.javaClass.simpleName}"))
            }
        }
        return Result.failure(Exception(lastError))
    }

    // ── Refresh token ────────────────────────────────────────────────────────

    /**
     * Rinnova l'access token se scaduto. Se il refresh token non è più valido
     * l'utente deve rifare il login nella WebView.
     */
    suspend fun refreshTokenIfNeeded(): Result<Unit> {
        if (!storage.isGarminTokenExpired()) return Result.success(Unit)

        val refreshToken = storage.garminRefreshToken
            ?: return Result.failure(Exception("Sessione Garmin scaduta — effettua nuovamente il login"))
        val clientId = storage.garminClientId ?: GARMIN_DI_CLIENT_IDS.first()

        return try {
            val response = diAuthApi.refreshToken(
                basicAuth    = buildBasicAuth(clientId),
                clientId     = clientId,
                refreshToken = refreshToken
            )
            when {
                response.isSuccessful ->
                    if (saveTokens(response.body(), clientId, fallbackRefresh = refreshToken)) {
                        Result.success(Unit)
                    } else {
                        Result.failure(Exception("Refresh fallito: token vuoto"))
                    }

                response.code() in 400..403 -> {
                    // Refresh token rifiutato → serve un nuovo login
                    storage.clearGarmin()
                    Result.failure(
                        Exception("Sessione Garmin scaduta (${response.code()}) — effettua nuovamente il login")
                    )
                }

                else -> Result.failure(Exception("Refresh fallito (${response.code()}), riprovo più tardi"))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Errore refresh token: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    // ── Upload FIT ───────────────────────────────────────────────────────────

    suspend fun uploadFitFile(fitFile: File): Result<String> {
        val refreshResult = refreshTokenIfNeeded()
        if (refreshResult.isFailure) {
            return Result.failure(refreshResult.exceptionOrNull() ?: Exception("Refresh fallito"))
        }

        val token = storage.garminAccessToken
            ?: return Result.failure(Exception("Non autenticato su Garmin"))

        return try {
            val requestBody = fitFile.asRequestBody("application/octet-stream".toMediaTypeOrNull())
            val part = MultipartBody.Part.createFormData("file", fitFile.name, requestBody)

            val response = uploadApi.uploadFitFile(bearerToken = token, file = part)

            when {
                response.isSuccessful -> {
                    val activityId = response.body()
                        ?.detailedImportResult
                        ?.successes
                        ?.firstOrNull()
                        ?.internalId
                        ?.toString()
                        ?: "sconosciuto"
                    Result.success(activityId)
                }
                response.code() == 409 ->
                    Result.failure(Exception(DUPLICATE_MESSAGE))
                response.code() == 401 -> {
                    storage.clearGarmin()
                    Result.failure(Exception("Sessione scaduta — effettua nuovamente il login Garmin"))
                }
                else -> {
                    val err = response.errorBody()?.string()?.take(200)
                    Result.failure(Exception("Upload fallito (${response.code()}): $err"))
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception("Errore upload: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    // ── Logout / stato ───────────────────────────────────────────────────────

    fun logout() = storage.clearGarmin()

    val isLoggedIn get() = storage.isGarminLoggedIn

    // ── Helpers ──────────────────────────────────────────────────────────────

    private fun saveTokens(
        body: GarminDiTokenResponse?,
        clientId: String,
        fallbackRefresh: String? = null
    ): Boolean {
        if (body == null) return false
        val accessToken = body.accessToken
        if (accessToken.isNullOrBlank()) return false

        storage.garminAccessToken  = "Bearer $accessToken"
        storage.garminRefreshToken = body.refreshToken ?: fallbackRefresh
        storage.garminClientId     = clientId
        body.expiresIn?.let {
            // 60 s di margine
            storage.garminTokenExpiry = System.currentTimeMillis() + (it - 60) * 1000
        }
        return true
    }

    /** Basic base64("<clientId>:") con password vuota, come richiesto da diauth.garmin.com. */
    private fun buildBasicAuth(clientId: String): String {
        val encoded = Base64.encodeToString("$clientId:".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "Basic $encoded"
    }

    companion object {
        const val DUPLICATE_MESSAGE = "Attività già presente su Garmin Connect"
    }
}
