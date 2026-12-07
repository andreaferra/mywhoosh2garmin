package com.mywhoosh2garmin.repository

import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.mywhoosh2garmin.network.RetrofitClient
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.LocalDate

// ── Modello ──────────────────────────────────────────────────────────────────

data class GarminActivitySummary(
    val name: String,
    val startLocal: String,      // "2026-12-07 08:01:02"
    val typeKey: String?,
    val durationSec: Double?,
    val distanceM: Double?,
    val trainingLoad: Double?,
    val aerobicEffect: Double?
)

/** Riassunto salute e sport. Ogni campo è null se Garmin non l'ha restituito. */
data class GarminSummary(
    val date: LocalDate,
    // Oggi
    val steps: Int? = null,
    val stepGoal: Int? = null,
    val totalCalories: Int? = null,
    val activeCalories: Int? = null,
    val restingHr: Int? = null,
    val avgStress: Int? = null,
    val bodyBatteryNow: Int? = null,
    val bodyBatteryHigh: Int? = null,
    val bodyBatteryLow: Int? = null,
    val intensityMinutes: Int? = null,
    val distanceM: Double? = null,
    // Sonno (notte scorsa)
    val sleepSeconds: Int? = null,
    val sleepScore: Int? = null,
    // Recupero
    val hrvLastNight: Int? = null,
    val hrvWeekly: Int? = null,
    val hrvStatus: String? = null,
    val readinessScore: Int? = null,
    val readinessLevel: String? = null,
    // Forma
    val vo2Max: Double? = null,
    val vo2MaxCycling: Double? = null,
    val trainingStatus: String? = null,
    val acuteLoad: Int? = null,
    val chronicLoad: Int? = null,
    val loadRatioStatus: String? = null,
    // Ultimi 7 giorni
    val week: List<GarminActivitySummary> = emptyList(),
    val recent: List<GarminActivitySummary> = emptyList()
) {
    fun isEmpty(): Boolean = this == GarminSummary(date)
}

// ── Parser (senza dipendenze Android) ────────────────────────────────────────

/** Legge le risposte JSON di Garmin Connect in modo tollerante: un campo mancante resta null. */
internal object GarminStatsParser {

    fun build(
        date: LocalDate,
        summary: JsonElement?,
        sleep: JsonElement?,
        hrv: JsonElement?,
        maxMetrics: JsonElement?,
        readiness: JsonElement?,
        trainingStatus: JsonElement?,
        activities: JsonElement?
    ): GarminSummary {
        val vo2 = first(maxMetrics)
        val ready = first(readiness)
        val device = latestTrainingStatus(trainingStatus)
        val acts = activities(activities)
        val weekStart = date.minusDays(6).toString()
        val moderate = int(summary, "moderateIntensityMinutes")
        val vigorous = int(summary, "vigorousIntensityMinutes")

        return GarminSummary(
            date = date,
            steps = int(summary, "totalSteps"),
            stepGoal = int(summary, "dailyStepGoal"),
            totalCalories = int(summary, "totalKilocalories"),
            activeCalories = int(summary, "activeKilocalories"),
            restingHr = int(summary, "restingHeartRate"),
            avgStress = int(summary, "averageStressLevel")?.takeIf { it >= 0 },
            bodyBatteryNow = int(summary, "bodyBatteryMostRecentValue"),
            bodyBatteryHigh = int(summary, "bodyBatteryHighestValue"),
            bodyBatteryLow = int(summary, "bodyBatteryLowestValue"),
            // Garmin conta doppi i minuti vigorosi
            intensityMinutes = if (moderate == null && vigorous == null) null else (moderate ?: 0) + 2 * (vigorous ?: 0),
            distanceM = num(summary, "totalDistanceMeters"),
            sleepSeconds = int(sleep, "dailySleepDTO", "sleepTimeSeconds"),
            sleepScore = int(sleep, "dailySleepDTO", "sleepScores", "overall", "value"),
            hrvLastNight = int(hrv, "hrvSummary", "lastNightAvg"),
            hrvWeekly = int(hrv, "hrvSummary", "weeklyAvg"),
            hrvStatus = str(hrv, "hrvSummary", "status"),
            readinessScore = int(ready, "score"),
            readinessLevel = str(ready, "level"),
            vo2Max = num(vo2, "generic", "vo2MaxPreciseValue") ?: num(vo2, "generic", "vo2MaxValue"),
            vo2MaxCycling = num(vo2, "cycling", "vo2MaxPreciseValue") ?: num(vo2, "cycling", "vo2MaxValue"),
            trainingStatus = statusLabel(str(device, "trainingStatusFeedbackPhrase")),
            acuteLoad = int(device, "acuteTrainingLoadDTO", "dailyTrainingLoadAcute"),
            chronicLoad = int(device, "acuteTrainingLoadDTO", "dailyTrainingLoadChronic"),
            loadRatioStatus = str(device, "acuteTrainingLoadDTO", "acwrStatus"),
            week = acts.filter { it.startLocal.take(10) >= weekStart },
            recent = acts.take(5)
        )
    }

    /** Stato allenamento: "PRODUCTIVE_1" → "Produttivo". */
    fun statusLabel(phrase: String?): String? {
        if (phrase.isNullOrBlank()) return null
        val p = phrase.uppercase()
        return when {
            p.startsWith("UNPRODUCTIVE") -> "Improduttivo"
            p.startsWith("PRODUCTIVE") -> "Produttivo"
            p.startsWith("MAINTAINING") -> "Mantenimento"
            p.startsWith("RECOVERY") -> "Recupero"
            p.startsWith("PEAKING") -> "Picco di forma"
            p.startsWith("OVERREACHING") -> "Sovraccarico"
            p.startsWith("DETRAINING") -> "Perdita di forma"
            p.startsWith("STRAINED") -> "Sotto sforzo"
            p.startsWith("NO_STATUS") -> "Nessuno stato"
            else -> phrase.substringBefore('_').lowercase().replaceFirstChar { it.uppercase() }
        }
    }

    /** Il training status è indicizzato per ID dispositivo: si prende il primo con dati. */
    private fun latestTrainingStatus(root: JsonElement?): JsonElement? {
        val byDevice = path(root, "mostRecentTrainingStatus", "latestTrainingStatusData") as? JsonObject ?: return null
        return byDevice.entrySet().map { it.value }.firstOrNull { it.isJsonObject && str(it, "trainingStatusFeedbackPhrase") != null }
            ?: byDevice.entrySet().map { it.value }.firstOrNull { it.isJsonObject }
    }

    private fun activities(root: JsonElement?): List<GarminActivitySummary> {
        if (root == null || !root.isJsonArray) return emptyList()
        return root.asJsonArray.mapNotNull { a ->
            if (!a.isJsonObject) return@mapNotNull null
            GarminActivitySummary(
                name = str(a, "activityName") ?: "Attività",
                startLocal = str(a, "startTimeLocal") ?: "",
                typeKey = str(a, "activityType", "typeKey"),
                durationSec = num(a, "duration"),
                distanceM = num(a, "distance"),
                trainingLoad = num(a, "activityTrainingLoad"),
                aerobicEffect = num(a, "aerobicTrainingEffect")
            )
        }
    }

    /**
     * Serie di una seduta di forza (activity-service/activity/{id}/exerciseSets).
     * Peso: Garmin lo restituisce in grammi (es. 60000.0 = 60 kg); valori < 1000 trattati come kg.
     */
    fun strengthDetail(start: java.time.LocalDateTime, root: JsonElement?): com.mywhoosh2garmin.analysis.TrainingLoad.StrengthDetail? {
        val sets = path(root, "exerciseSets")?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        var active = 0
        var legSets = 0
        var tonnage = 0.0
        for (el in sets) {
            if (!el.isJsonObject) continue
            val type = str(el, "setType")
            if (type != null && type != "ACTIVE") continue
            active++
            val ex = path(el, "exercises")?.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull()
            if (com.mywhoosh2garmin.analysis.TrainingLoad.isLegExercise(str(ex, "category"), str(ex, "name"))) legSets++
            val reps = num(el, "repetitionCount") ?: 0.0
            val w = num(el, "weight")?.takeIf { it > 0 } ?: 0.0
            tonnage += (if (w >= 1000) w / 1000 else w) * reps
        }
        if (active == 0) return null
        return com.mywhoosh2garmin.analysis.TrainingLoad.StrengthDetail(start, tonnage, legSets.toDouble() / active, active)
    }

    // ── Helper ───────────────────────────────────────────────────────────────

    private fun first(e: JsonElement?): JsonElement? =
        if (e != null && e.isJsonArray) e.asJsonArray.firstOrNull() else e

    fun path(e: JsonElement?, vararg keys: String): JsonElement? {
        var cur = e
        for (k in keys) {
            cur = (cur as? JsonObject)?.get(k) ?: return null
            if (cur.isJsonNull) return null
        }
        return cur
    }

    fun num(e: JsonElement?, vararg keys: String): Double? {
        val v = path(e, *keys) ?: return null
        if (!v.isJsonPrimitive) return null
        val p = v.asJsonPrimitive
        return if (p.isNumber) p.asDouble else p.asString.toDoubleOrNull()
    }

    fun int(e: JsonElement?, vararg keys: String): Int? = num(e, *keys)?.let { Math.round(it).toInt() }

    fun str(e: JsonElement?, vararg keys: String): String? {
        val v = path(e, *keys) ?: return null
        return if (v.isJsonPrimitive) v.asString.takeIf { it.isNotBlank() } else null
    }
}

// ── Repository ───────────────────────────────────────────────────────────────

/**
 * Statistiche da Garmin Connect con lo stesso token DI usato per gli upload (API non ufficiale,
 * endpoint come nella libreria python-garminconnect). Ogni sezione è indipendente: se una
 * chiamata fallisce, le altre si mostrano lo stesso.
 */
class GarminStatsRepository(context: Context) {

    private val api = RetrofitClient.garminDataApi
    private val storage = TokenStorage(context)
    private val auth = GarminRepository(context)

    @Volatile private var unauthorized = false

    suspend fun loadSummary(date: LocalDate = LocalDate.now()): Result<GarminSummary> {
        val refresh = auth.refreshTokenIfNeeded()
        if (refresh.isFailure) {
            return Result.failure(Exception(refresh.exceptionOrNull()?.message ?: "Sessione Garmin scaduta"))
        }
        val token = storage.garminAccessToken
            ?: return Result.failure(Exception("Non collegato a Garmin"))
        unauthorized = false

        return try {
            val name = displayName(token)
            val d = date.toString()
            val result = coroutineScope {
                val summary = async { name?.let { get(token, "usersummary-service/usersummary/daily/$it", mapOf("calendarDate" to d)) } }
                val sleep = async {
                    name?.let { get(token, "wellness-service/wellness/dailySleepData/$it", mapOf("date" to d, "nonSleepBufferMinutes" to "60")) }
                }
                val hrv = async { get(token, "hrv-service/hrv/$d") }
                val vo2 = async { get(token, "metrics-service/metrics/maxmet/daily/$d/$d") }
                val readiness = async { get(token, "metrics-service/metrics/trainingreadiness/$d") }
                val status = async { get(token, "metrics-service/metrics/trainingstatus/aggregated/$d") }
                val activities = async {
                    get(token, "activitylist-service/activities/search/activities", mapOf("start" to "0", "limit" to "30"))
                }
                GarminStatsParser.build(
                    date, summary.await(), sleep.await(), hrv.await(), vo2.await(),
                    readiness.await(), status.await(), activities.await()
                )
            }
            when {
                unauthorized && result.isEmpty() -> {
                    storage.clearGarmin()
                    Result.failure(Exception("Sessione Garmin scaduta: rifai il login Garmin"))
                }
                result.isEmpty() -> Result.failure(Exception("Garmin non ha restituito statistiche"))
                else -> Result.success(result)
            }
        } catch (e: Exception) {
            Result.failure(Exception("Errore di rete: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    /** Serie e kg delle sedute di forza da [since] in poi (per il carico misto). Vuota se Garmin non risponde. */
    suspend fun loadStrengthDetails(since: LocalDate): List<com.mywhoosh2garmin.analysis.TrainingLoad.StrengthDetail> {
        if (auth.refreshTokenIfNeeded().isFailure) return emptyList()
        val token = storage.garminAccessToken ?: return emptyList()
        val list = get(
            token, "activitylist-service/activities/search/activities",
            mapOf("start" to "0", "limit" to "100", "startDate" to since.toString())
        )?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()

        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val out = mutableListOf<com.mywhoosh2garmin.analysis.TrainingLoad.StrengthDetail>()
        for (a in list) {
            val type = GarminStatsParser.str(a, "activityType", "typeKey") ?: continue
            if (!type.contains("strength")) continue
            val id = GarminStatsParser.num(a, "activityId")?.toLong() ?: continue
            val start = GarminStatsParser.str(a, "startTimeLocal")
                ?.let { runCatching { java.time.LocalDateTime.parse(it, fmt) }.getOrNull() } ?: continue
            if (start.toLocalDate().isBefore(since)) continue
            GarminStatsParser.strengthDetail(start, get(token, "activity-service/activity/$id/exerciseSets"))?.let { out += it }
        }
        return out
    }

    private suspend fun displayName(token: String): String? {
        storage.garminDisplayName?.let { return it }
        val profile = get(token, "userprofile-service/socialprofile") ?: return null
        val name = GarminStatsParser.str(profile, "displayName")
        if (name != null) storage.garminDisplayName = name
        return name
    }

    private suspend fun get(token: String, path: String, params: Map<String, String> = emptyMap()): JsonElement? =
        try {
            val r = api.getJson(path, token, params)
            if (r.code() == 401) unauthorized = true
            if (r.isSuccessful) r.body() else null
        } catch (e: Exception) {
            null
        }
}
