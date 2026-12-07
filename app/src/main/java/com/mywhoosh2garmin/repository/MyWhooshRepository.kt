package com.mywhoosh2garmin.repository

import android.content.Context
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.network.MyWhooshLoginRequest
import com.mywhoosh2garmin.network.RetrofitClient
import java.io.File

class MyWhooshRepository(private val context: Context) {

    private val api = RetrofitClient.myWhooshApi
    private val storage = TokenStorage(context)

    // ── Auth ─────────────────────────────────────────────────────────────────

    suspend fun login(email: String, password: String): Result<Unit> {
        return try {
            val response = api.login(MyWhooshLoginRequest(email, password))
            if (response.isSuccessful) {
                val body = response.body()
                val token = body?.token
                val whooshId = body?.whooshId
                if (!token.isNullOrBlank() && !whooshId.isNullOrBlank()) {
                    storage.myWhooshToken = "Bearer $token"
                    storage.myWhooshWhooshId = whooshId
                    Result.success(Unit)
                } else {
                    Result.failure(Exception(body?.errorMessage ?: "Login fallito"))
                }
            } else {
                Result.failure(Exception("Errore server: ${response.code()}"))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Errore di rete: ${e.message}"))
        }
    }

    fun logout() = storage.clearMyWhoosh()

    // ── Attività ─────────────────────────────────────────────────────────────

    /** Restituisce le attività ordinate dalla più recente alla meno recente. */
    suspend fun getRecentActivities(pageSize: Int = 10): Result<List<MyWhooshActivity>> {
        val token = storage.myWhooshToken
            ?: return Result.failure(Exception("Non autenticato su MyWhoosh"))
        val whooshId = storage.myWhooshWhooshId
            ?: return Result.failure(Exception("WhooshId mancante"))

        return try {
            val response = api.getRideLogs(token, whooshId, pageSize)
            if (response.isSuccessful) {
                val activities = (response.body()?.rideLogs ?: emptyList())
                    .map { log ->
                        MyWhooshActivity(
                            id = log.id,
                            name = log.name ?: "Attività MyWhoosh",
                            startTime = log.startTime,
                            durationSeconds = log.durationSeconds,
                            distanceMeters = log.distanceMeters,
                            avgPowerWatts = log.avgPower,
                            avgHeartRate = log.avgHeartRate,
                            fitFileUrl = log.fitFileUrl
                        )
                    }
                    // Non ci si fida dell'ordine del server: il Worker dipende da "più recente per prima"
                    .sortedByDescending { it.startTime }
                Result.success(activities)
            } else {
                Result.failure(Exception("Errore: ${response.code()}"))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Errore di rete: ${e.message}"))
        }
    }

    // ── Download FIT ─────────────────────────────────────────────────────────

    suspend fun downloadFitFile(activity: MyWhooshActivity): Result<File> {
        val token = storage.myWhooshToken
            ?: return Result.failure(Exception("Non autenticato"))
        val url = activity.fitFileUrl
            ?: return Result.failure(Exception("URL file FIT non disponibile"))

        return try {
            val response = api.downloadFitFile(url, token)
            if (response.isSuccessful) {
                val body = response.body()
                    ?: return Result.failure(Exception("File vuoto"))

                val fitFile = File(context.cacheDir, "mywhoosh_${activity.id}.fit")
                fitFile.outputStream().use { out ->
                    body.byteStream().use { it.copyTo(out) }
                }
                Result.success(fitFile)
            } else {
                Result.failure(Exception("Download fallito: ${response.code()}"))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Errore download: ${e.message}"))
        }
    }

    val isLoggedIn get() = storage.isMyWhooshLoggedIn
}
