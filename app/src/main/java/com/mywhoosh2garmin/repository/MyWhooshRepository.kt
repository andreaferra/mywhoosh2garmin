package com.mywhoosh2garmin.repository

import android.content.Context
import android.net.Uri
import com.google.gson.JsonObject
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.network.MYWHOOSH_ACTIVITIES_URL
import com.mywhoosh2garmin.network.MyWhooshLoginRequest
import com.mywhoosh2garmin.network.RetrofitClient
import java.io.File
import java.util.UUID

class MyWhooshRepository(private val context: Context) {

    private val api = RetrofitClient.myWhooshApi
    private val storage = TokenStorage(context)

    // ── Auth ─────────────────────────────────────────────────────────────────

    suspend fun login(email: String, password: String): Result<Unit> {
        return try {
            val response = api.login(
                MyWhooshLoginRequest(
                    username = email.trim(),
                    password = password,
                    correlationId = UUID.randomUUID().toString(),
                    deviceId = storage.myWhooshDeviceId
                )
            )
            val body = response.body()
            when {
                !response.isSuccessful -> {
                    val err = response.errorBody()?.string()?.take(200).orEmpty()
                    Result.failure(Exception("Login MyWhoosh: errore server ${response.code()} $err".trim()))
                }
                body?.success == false || body?.accessToken.isNullOrBlank() ->
                    Result.failure(Exception(body?.message?.takeIf { it.isNotBlank() } ?: "Email o password errate"))
                else -> {
                    storage.myWhooshToken = "Bearer ${body!!.accessToken}"
                    storage.myWhooshWhooshId = body.whooshId
                    Result.success(Unit)
                }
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

        // La forma del body non è documentata: si provano le varianti note, in ordine
        val bodies = listOf(
            JsonObject(),
            JsonObject().apply { addProperty("limit", pageSize); addProperty("offset", 0) },
            JsonObject().apply { addProperty("page", 1); addProperty("limit", pageSize) }
        )
        var lastError = "Lista attività MyWhoosh non disponibile"
        return try {
            for (body in bodies) {
                val response = api.getActivities(MYWHOOSH_ACTIVITIES_URL, token, body)
                if (response.code() == 401) {
                    storage.clearMyWhoosh()
                    return Result.failure(Exception("Sessione MyWhoosh scaduta: rifai il login MyWhoosh"))
                }
                if (!response.isSuccessful) {
                    lastError = "Lista attività MyWhoosh: errore ${response.code()}"
                    continue
                }
                val root = response.body()
                if (MyWhooshActivityParser.extractList(root) == null) {
                    lastError = "Lista attività MyWhoosh: risposta in formato inatteso"
                    continue
                }
                return Result.success(MyWhooshActivityParser.parse(root, whooshId).take(pageSize))
            }
            Result.failure(Exception(lastError))
        } catch (e: Exception) {
            Result.failure(Exception("Errore di rete: ${e.message}"))
        }
    }

    /**
     * Tutte le attività dalla più recente fino a [fromEpochSec] (o fin dove MyWhoosh le restituisce).
     * Paginazione con limit/offset; se il server ignora l'offset ci si ferma alla prima pagina.
     */
    suspend fun getActivitiesSince(
        fromEpochSec: Long,
        pageSize: Int = 100,
        maxPages: Int = 10
    ): Result<List<MyWhooshActivity>> {
        val token = storage.myWhooshToken
            ?: return Result.failure(Exception("Non autenticato su MyWhoosh"))
        val whooshId = storage.myWhooshWhooshId
        val all = LinkedHashMap<String, MyWhooshActivity>()

        try {
            for (page in 0 until maxPages) {
                val body = JsonObject().apply {
                    addProperty("limit", pageSize)
                    addProperty("offset", page * pageSize)
                }
                val response = api.getActivities(MYWHOOSH_ACTIVITIES_URL, token, body)
                if (response.code() == 401) {
                    storage.clearMyWhoosh()
                    return Result.failure(Exception("Sessione MyWhoosh scaduta: rifai il login MyWhoosh"))
                }
                if (!response.isSuccessful) break
                val items = MyWhooshActivityParser.parse(response.body(), whooshId)
                val fresh = items.filter { all.putIfAbsent(it.id, it) == null }
                if (fresh.isEmpty()) break                          // pagina vuota o offset ignorato
                if (items.minOf { it.startTime } < fromEpochSec) break // arrivati prima del periodo
                if (items.size < pageSize) break                    // ultima pagina
            }
        } catch (e: Exception) {
            if (all.isEmpty()) return Result.failure(Exception("Errore di rete: ${e.message}"))
        }

        if (all.isEmpty()) return getRecentActivities(pageSize) // ripiego sulle varianti note
        return Result.success(all.values.sortedByDescending { it.startTime })
    }

    // ── Download FIT ─────────────────────────────────────────────────────────

    suspend fun downloadFitFile(activity: MyWhooshActivity): Result<File> {
        val url = activity.fitFileUrl
            ?: return Result.failure(Exception("URL file FIT non disponibile per \"${activity.name}\""))
        // Il token va solo ai server MyWhoosh, mai a S3 o altri host
        val host = Uri.parse(url).host.orEmpty()
        val token = if (host == "mywhoosh.com" || host.endsWith(".mywhoosh.com")) storage.myWhooshToken else null

        return try {
            val response = api.downloadFitFile(url, token)
            if (!response.isSuccessful) {
                return Result.failure(Exception("Download FIT fallito: ${response.code()}"))
            }
            val body = response.body() ?: return Result.failure(Exception("File FIT vuoto"))

            val fitFile = File(context.cacheDir, "mywhoosh_${activity.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.fit")
            fitFile.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }

            // Anche i .dms di MyWhoosh sono FIT: si controlla la firma ".FIT" (byte 8-11)
            val head = fitFile.inputStream().use { input -> ByteArray(12).also { input.read(it) } }
            if (String(head, 8, 4, Charsets.US_ASCII) != ".FIT") {
                fitFile.delete()
                return Result.failure(Exception("Il file scaricato non è un FIT valido"))
            }
            Result.success(fitFile)
        } catch (e: Exception) {
            Result.failure(Exception("Errore download: ${e.message}"))
        }
    }

    val isLoggedIn get() = storage.isMyWhooshLoggedIn
}
