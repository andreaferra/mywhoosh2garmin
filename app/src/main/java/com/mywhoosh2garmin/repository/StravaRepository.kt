package com.mywhoosh2garmin.repository

import android.content.Context
import com.mywhoosh2garmin.analysis.TrainingLoad
import com.mywhoosh2garmin.network.RetrofitClient
import com.mywhoosh2garmin.network.STRAVA_REDIRECT_URI
import com.mywhoosh2garmin.network.StravaActivity
import com.mywhoosh2garmin.network.stravaAuthorizeUrl
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Strava (API ufficiale v3) in sola lettura. Il login è OAuth nel browser con l'app API
 * dell'utente; il ritorno arriva su [STRAVA_REDIRECT_URI] (StravaAuthCallbackActivity).
 */
class StravaRepository(context: Context) {

    private val api = RetrofitClient.stravaApi
    private val storage = TokenStorage(context)

    val clientId: String? get() = storage.stravaClientId
    val isConfigured: Boolean get() = !storage.stravaClientId.isNullOrBlank() && !storage.stravaClientSecret.isNullOrBlank()
    val isLoggedIn: Boolean get() = !storage.stravaRefreshToken.isNullOrBlank()

    /** Salva Client ID e (se non vuoto) Client Secret, poi restituisce l'URL di autorizzazione. */
    fun prepareLogin(clientId: String, clientSecret: String): String {
        storage.stravaClientId = clientId.trim()
        if (clientSecret.isNotBlank()) storage.stravaClientSecret = clientSecret.trim()
        return stravaAuthorizeUrl(clientId.trim())
    }

    suspend fun exchangeCode(code: String): Result<Unit> {
        val id = storage.stravaClientId
        val secret = storage.stravaClientSecret
        if (id.isNullOrBlank() || secret.isNullOrBlank()) return Result.failure(Exception("Client ID o Client Secret Strava mancanti"))
        return tokenRequest(
            mapOf("client_id" to id, "client_secret" to secret, "code" to code, "grant_type" to "authorization_code")
        )
    }

    fun logout() = storage.clearStravaTokens()

    /** Attività dal giorno [since] (incluso) a oggi, tutte le pagine. */
    suspend fun activitiesSince(since: LocalDate): Result<List<StravaActivity>> {
        val token = validToken().getOrElse { return Result.failure(it) }
        val after = since.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() - 1
        val all = mutableListOf<StravaActivity>()
        return try {
            for (page in 1..10) {
                val r = api.activities("Bearer $token", after, page)
                if (r.code() == 401) {
                    storage.clearStravaTokens()
                    return Result.failure(Exception("Sessione Strava scaduta: ricollega Strava"))
                }
                if (r.code() == 429) return Result.failure(Exception("Troppe richieste a Strava: riprova tra qualche minuto"))
                if (!r.isSuccessful) return Result.failure(Exception("Strava: errore ${r.code()}"))
                val items = r.body().orEmpty()
                all += items
                if (items.size < 100) break
            }
            Result.success(all)
        } catch (e: Exception) {
            Result.failure(Exception("Errore di rete Strava: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    private suspend fun validToken(): Result<String> {
        val access = storage.stravaAccessToken
        if (!access.isNullOrBlank() && System.currentTimeMillis() / 1000 < storage.stravaExpiresAt - 60) {
            return Result.success(access)
        }
        val refresh = storage.stravaRefreshToken ?: return Result.failure(Exception("Strava non collegato"))
        val id = storage.stravaClientId
        val secret = storage.stravaClientSecret
        if (id.isNullOrBlank() || secret.isNullOrBlank()) return Result.failure(Exception("Client ID o Client Secret Strava mancanti"))
        val r = tokenRequest(mapOf("client_id" to id, "client_secret" to secret, "refresh_token" to refresh, "grant_type" to "refresh_token"))
        return r.map { storage.stravaAccessToken ?: "" }
    }

    private suspend fun tokenRequest(fields: Map<String, String>): Result<Unit> = try {
        val r = api.token(fields)
        val body = r.body()
        when {
            r.code() == 400 || r.code() == 401 -> {
                if (fields["grant_type"] == "refresh_token") storage.clearStravaTokens()
                Result.failure(Exception("Strava ha rifiutato l'accesso (${r.code()}): controlla Client ID/Secret o ricollega"))
            }
            !r.isSuccessful || body?.accessToken.isNullOrBlank() ->
                Result.failure(Exception("Login Strava non riuscito (${r.code()})"))
            else -> {
                storage.stravaAccessToken = body!!.accessToken
                body.refreshToken?.let { storage.stravaRefreshToken = it }
                storage.stravaExpiresAt = body.expiresAt ?: 0L
                Result.success(Unit)
            }
        }
    } catch (e: Exception) {
        Result.failure(Exception("Errore di rete Strava: ${e.message ?: e.javaClass.simpleName}"))
    }

    companion object {
        /** Attività Strava → modello del calcolo carico. */
        fun toLoadActivity(a: StravaActivity): TrainingLoad.Activity? {
            val start = a.startDateLocal?.removeSuffix("Z")
                ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return null
            val sport = a.sportType ?: a.type
            return TrainingLoad.Activity(
                id = a.id.toString(),
                name = a.name ?: "Attività",
                start = start,
                kind = TrainingLoad.kindOf(sport),
                movingSec = a.movingTime ?: 0,
                relativeEffort = a.sufferScore,
                distanceM = a.distance ?: 0.0,
                indoor = a.trainer == true || sport == "VirtualRide"
            )
        }
    }
}
