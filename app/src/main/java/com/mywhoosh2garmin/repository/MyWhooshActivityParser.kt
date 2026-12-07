package com.mywhoosh2garmin.repository

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.network.MYWHOOSH_S3_RIDE_URL
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Legge la lista attività MyWhoosh in modo tollerante: la forma della risposta non è documentata.
 * Chiavi provate come in github.com/marcelorodrigo/mywhoosh-to-garmin. Niente dipendenze Android.
 */
internal object MyWhooshActivityParser {

    private val LIST_KEYS = listOf("activities", "data", "rides", "rideHistory", "items", "results")
    private val URL_KEYS = listOf("downloadUrl", "fitFileUrl", "fileUrl", "s3Url", "fitFile", "FitFileUrl")
    private val FILE_KEY_KEYS = listOf("fileKey", "fitFileKey", "key")

    fun extractList(root: JsonElement?): JsonArray? {
        if (root == null || root.isJsonNull) return null
        if (root.isJsonArray) return root.asJsonArray
        if (!root.isJsonObject) return null
        val obj = root.asJsonObject
        for (k in LIST_KEYS) {
            val v = obj.get(k) ?: continue
            if (v.isJsonArray) return v.asJsonArray
            // es. {"data": {"activities": [...]}}
            if (v.isJsonObject) extractList(v)?.let { return it }
        }
        return null
    }

    fun parse(root: JsonElement?, whooshId: String?): List<MyWhooshActivity> {
        val list = extractList(root) ?: return emptyList()
        return list.mapNotNull { el -> if (el.isJsonObject) toActivity(el.asJsonObject, whooshId) else null }
            .sortedByDescending { it.startTime }
    }

    fun toActivity(o: JsonObject, whooshId: String?): MyWhooshActivity? {
        val id = str(o, "id", "_id", "Id", "activityId", "rideId") ?: return null
        return MyWhooshActivity(
            id = id,
            name = str(o, "title", "name", "RideName", "rideName", "worldName") ?: "Attività MyWhoosh",
            startTime = epochSeconds(o, "startDatetime", "date", "startTime", "createdAt", "StartTime", "start_time") ?: 0L,
            durationSeconds = num(o, "duration", "Duration", "elapsedTime", "movingTime")?.toInt()
                ?: str(o, "rideDuration")?.let { clockToSeconds(it) } ?: 0,
            distanceMeters = distanceMeters(o),
            avgPowerWatts = num(o, "avgPower", "averagePower", "AvgPower")?.toInt(),
            avgHeartRate = num(o, "avgHeartRate", "averageHeartRate", "AvgHeartRate", "heartrate")?.toInt(),
            fitFileUrl = fitUrl(o, whooshId),
            fileId = str(o, "activityFileId", "fileId")
        )
    }

    fun fitUrl(o: JsonObject, whooshId: String?): String? {
        str(o, *URL_KEYS.toTypedArray())?.takeIf { it.startsWith("http") }?.let { return it }
        if (str(o, "activityFileId") != null) return null // download in due passi (getDownloadUrl)
        val fileKey = str(o, *FILE_KEY_KEYS.toTypedArray()) ?: return null
        val userId = str(o, "userId", "UserId", "whooshId") ?: whooshId ?: return null
        return MYWHOOSH_S3_RIDE_URL + userId + "/" + fileKey
    }

    /** "01:02:03" / "62:03" / "3723" → secondi */
    fun clockToSeconds(s: String): Int? {
        val parts = s.trim().split(":").map { it.trim().toDoubleOrNull() ?: return null }
        return when (parts.size) {
            1 -> parts[0].toInt()
            2 -> (parts[0] * 60 + parts[1]).toInt()
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]).toInt()
            else -> null
        }
    }

    private fun distanceMeters(o: JsonObject): Double {
        val v = num(o, "distance", "Distance", "distanceMeters") ?: return 0.0
        // Valori piccoli sono quasi certamente km
        return if (v in 0.0..500.0) v * 1000 else v
    }

    private fun epochSeconds(o: JsonObject, vararg keys: String): Long? {
        for (k in keys) {
            val v = o.get(k) ?: continue
            if (!v.isJsonPrimitive) continue
            val p = v.asJsonPrimitive
            if (p.isNumber) {
                val n = p.asDouble.toLong()
                return if (n > 100_000_000_000L) n / 1000 else n // millisecondi → secondi
            }
            if (p.isString) {
                val s = p.asString
                s.toLongOrNull()?.let { n -> return if (n > 100_000_000_000L) n / 1000 else n }
                try { return Instant.parse(s).epochSecond } catch (e: DateTimeParseException) {}
                try { return OffsetDateTime.parse(s).toEpochSecond() } catch (e: DateTimeParseException) {}
                try { return Instant.parse(s + "Z").epochSecond } catch (e: DateTimeParseException) {}
            }
        }
        return null
    }

    private fun str(o: JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val v = o.get(k) ?: continue
            if (v.isJsonPrimitive) {
                val s = v.asString
                if (s.isNotBlank()) return s
            }
        }
        return null
    }

    private fun num(o: JsonObject, vararg keys: String): Double? {
        for (k in keys) {
            val v = o.get(k) ?: continue
            if (v.isJsonPrimitive) {
                val p = v.asJsonPrimitive
                if (p.isNumber) return p.asDouble
                p.asString.toDoubleOrNull()?.let { return it }
            }
        }
        return null
    }
}
