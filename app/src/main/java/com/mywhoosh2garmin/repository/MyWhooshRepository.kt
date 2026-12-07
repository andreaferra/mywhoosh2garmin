package com.mywhoosh2garmin.repository

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.google.gson.JsonObject
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.network.MYWHOOSH_ACTIVITIES_URL
import com.mywhoosh2garmin.network.MYWHOOSH_DOWNLOAD_URL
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
            Result.failure(Exception("Errore di rete: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    fun logout() = storage.clearMyWhoosh()

    // ── Attività ─────────────────────────────────────────────────────────────

    /** Restituisce le attività ordinate dalla più recente alla meno recente. */
    suspend fun getRecentActivities(pageSize: Int = 10): Result<List<MyWhooshActivity>> =
        fetchActivities(fromEpochSec = null, maxPages = 1).map { it.take(pageSize) }

    /** Tutte le attività dalla più recente fino a [fromEpochSec] (pagine successive finché servono). */
    suspend fun getActivitiesSince(fromEpochSec: Long, maxPages: Int = 20): Result<List<MyWhooshActivity>> =
        fetchActivities(fromEpochSec, maxPages)

    private suspend fun fetchActivities(fromEpochSec: Long?, maxPages: Int): Result<List<MyWhooshActivity>> {
        val token = storage.myWhooshToken
            ?: return Result.failure(Exception("Non autenticato su MyWhoosh"))
        val whooshId = storage.myWhooshWhooshId
        val all = LinkedHashMap<String, MyWhooshActivity>()

        try {
            for (page in 1..maxPages) {
                val body = JsonObject().apply {
                    addProperty("page", page)
                    addProperty("sortDate", "DESC")
                }
                val response = api.getActivities(MYWHOOSH_ACTIVITIES_URL, token, whooshId, body)
                if (response.code() == 401) {
                    storage.clearMyWhoosh()
                    return Result.failure(Exception("Sessione MyWhoosh scaduta: rifai il login MyWhoosh"))
                }
                if (!response.isSuccessful) {
                    if (all.isNotEmpty()) break // pagine successive non disponibili: si tiene quanto letto
                    val err = response.errorBody()?.string()?.let { serverMessage(it) }.orEmpty()
                    return Result.failure(Exception("Lista attività MyWhoosh: errore ${response.code()} $err".trim()))
                }
                val root = response.body()
                if (MyWhooshActivityParser.extractList(root) == null) {
                    if (all.isNotEmpty()) break
                    val msg = (root as? JsonObject)?.get("message")?.takeIf { it.isJsonPrimitive }?.asString
                    return Result.failure(Exception("Lista attività MyWhoosh: ${msg ?: "risposta in formato inatteso"}"))
                }
                val items = MyWhooshActivityParser.parse(root, whooshId)
                val fresh = items.filter { all.putIfAbsent(it.id, it) == null }
                if (fresh.isEmpty()) break                                              // fine lista
                if (fromEpochSec == null) break                                         // basta la prima pagina
                if (items.minOf { it.startTime } in 1 until fromEpochSec) break          // arrivati prima del periodo
            }
        } catch (e: Exception) {
            if (all.isEmpty()) return Result.failure(Exception("Errore di rete: ${e.message ?: e.javaClass.simpleName}"))
        }
        return Result.success(all.values.sortedByDescending { it.startTime })
    }

    /** Estrae "message" da una risposta d'errore JSON di MyWhoosh, se c'è. */
    private fun serverMessage(body: String): String = try {
        (com.google.gson.JsonParser.parseString(body) as? JsonObject)?.get("message")?.asString ?: body.take(150)
    } catch (e: Exception) {
        body.take(150)
    }

    // ── Download FIT ─────────────────────────────────────────────────────────

    suspend fun downloadFitFile(activity: MyWhooshActivity): Result<File> {
        // 1) URL del file: diretto, oppure scambiando fileId con un URL S3 temporaneo
        val url = activity.fitFileUrl ?: activity.fileId?.let { fileId ->
            presignedUrl(fileId).getOrElse { return Result.failure(it) }
        } ?: return Result.failure(Exception("File FIT non disponibile per \"${activity.name}\""))

        // Il token va solo ai server MyWhoosh, mai a S3 o altri host
        val host = Uri.parse(url).host.orEmpty()
        val token = if (host == "mywhoosh.com" || host.endsWith(".mywhoosh.com")) storage.myWhooshToken else null

        // Su un thread di I/O: con @Streaming il corpo si legge qui, e Android vieta la rete sul main thread
        return withContext(Dispatchers.IO) { try {
            val response = api.downloadFitFile(url, token)
            if (!response.isSuccessful) {
                return@withContext Result.failure(Exception("Download FIT fallito: HTTP ${response.code()}"))
            }
            val body = response.body() ?: return@withContext Result.failure(Exception("File FIT vuoto"))

            val fitFile = File(context.cacheDir, "mywhoosh_${activity.id.replace(Regex("[^A-Za-z0-9._-]"), "_")}.fit")
            fitFile.outputStream().use { out -> body.byteStream().use { it.copyTo(out) } }

            // Anche i .dms di MyWhoosh sono FIT: si controlla la firma ".FIT" (byte 8-11)
            val head = fitFile.inputStream().use { input -> ByteArray(12).also { input.read(it) } }
            if (String(head, 8, 4, Charsets.US_ASCII) != ".FIT") {
                fitFile.delete()
                return@withContext Result.failure(Exception("Il file scaricato non è un FIT valido"))
            }
            Result.success(fitFile)
        } catch (e: Exception) {
            Log.e("MyWhooshRepository", "Download FIT", e)
            Result.failure(Exception("Errore download: ${e.message ?: e.javaClass.simpleName}", e))
        } }
    }

    /** POST download-activity-file {fileId} → {"data": "<URL S3 presigned>"} (valido circa 60 s). */
    private suspend fun presignedUrl(fileId: String): Result<String> {
        val token = storage.myWhooshToken ?: return Result.failure(Exception("Non autenticato su MyWhoosh"))
        return try {
            val body = JsonObject().apply { addProperty("fileId", fileId) }
            val response = api.getDownloadUrl(MYWHOOSH_DOWNLOAD_URL, token, storage.myWhooshWhooshId, body)
            if (response.code() == 401) {
                storage.clearMyWhoosh()
                return Result.failure(Exception("Sessione MyWhoosh scaduta: rifai il login MyWhoosh"))
            }
            if (!response.isSuccessful) {
                val err = response.errorBody()?.string()?.let { serverMessage(it) }.orEmpty()
                return Result.failure(Exception("Link download MyWhoosh: errore ${response.code()} $err".trim()))
            }
            val data = (response.body() as? JsonObject)?.get("data")
            val url = when {
                data == null || data.isJsonNull -> null
                data.isJsonPrimitive -> data.asString
                data.isJsonObject -> data.asJsonObject.get("url")?.takeIf { it.isJsonPrimitive }?.asString
                else -> null
            }
            if (url.isNullOrBlank() || !url.startsWith("http")) Result.failure(Exception("Link download MyWhoosh non ricevuto"))
            else Result.success(url)
        } catch (e: Exception) {
            Result.failure(Exception("Errore di rete: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    val isLoggedIn get() = storage.isMyWhooshLoggedIn
}
