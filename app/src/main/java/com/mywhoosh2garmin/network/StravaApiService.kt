package com.mywhoosh2garmin.network

import com.google.gson.annotations.SerializedName
import retrofit2.Response
import retrofit2.http.*

// API ufficiale Strava v3 (developers.strava.com). Serve un'app API Strava dell'utente
// (Client ID + Client Secret) con "Authorization Callback Domain" = localhost.

const val STRAVA_BASE_URL = "https://www.strava.com/"
const val STRAVA_REDIRECT_URI = "mywhoosh2garmin://localhost/strava"

fun stravaAuthorizeUrl(clientId: String): String =
    "https://www.strava.com/oauth/mobile/authorize" +
        "?client_id=$clientId" +
        "&redirect_uri=$STRAVA_REDIRECT_URI" +
        "&response_type=code" +
        "&approval_prompt=auto" +
        "&scope=read,activity:read_all"

data class StravaTokenResponse(
    @SerializedName("access_token")  val accessToken: String?,
    @SerializedName("refresh_token") val refreshToken: String?,
    @SerializedName("expires_at")    val expiresAt: Long?,
    @SerializedName("message")       val message: String?
)

data class StravaActivity(
    @SerializedName("id")                val id: Long,
    @SerializedName("name")              val name: String?,
    @SerializedName("sport_type")        val sportType: String?,
    @SerializedName("type")              val type: String?,
    @SerializedName("start_date_local")  val startDateLocal: String?,
    @SerializedName("moving_time")       val movingTime: Int?,
    @SerializedName("distance")          val distance: Double?,
    @SerializedName("suffer_score")      val sufferScore: Double?,
    @SerializedName("trainer")           val trainer: Boolean?,
    @SerializedName("average_heartrate") val averageHeartrate: Double?
)

interface StravaApiService {

    @FormUrlEncoded
    @POST("oauth/token")
    suspend fun token(@FieldMap fields: Map<String, String>): Response<StravaTokenResponse>

    @GET("api/v3/athlete/activities")
    suspend fun activities(
        @Header("Authorization") bearer: String,
        @Query("after") afterEpochSec: Long,
        @Query("page") page: Int,
        @Query("per_page") perPage: Int = 100
    ): Response<List<StravaActivity>>
}
