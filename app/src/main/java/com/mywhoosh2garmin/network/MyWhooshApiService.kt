package com.mywhoosh2garmin.network

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

// Fonti:
//  - login: documentazione della community (github.com/mywhoosh-community/mywhoosh-api)
//  - lista attività e download: github.com/Cyclenerd/mywhoosh-export (main.go)
// API non ufficiali: possono cambiare senza preavviso.

const val MYWHOOSH_ACTIVITIES_URL = "https://service14.mywhoosh.com/v2/rider/profile/activities"
const val MYWHOOSH_DOWNLOAD_URL = "https://service14.mywhoosh.com/v2/rider/profile/download-activity-file"
const val MYWHOOSH_S3_RIDE_URL = "https://mywhooshprod.s3.eu-west-1.amazonaws.com/ride/"

// ── Login ────────────────────────────────────────────────────────────────────

data class MyWhooshLoginRequest(
    @SerializedName("Username")      val username: String,
    @SerializedName("Password")      val password: String,
    @SerializedName("Platform")      val platform: String = "Android",
    @SerializedName("Action")        val action: Int = 1001,
    @SerializedName("CorrelationId") val correlationId: String,
    @SerializedName("DeviceId")      val deviceId: String,
    @SerializedName("Authorization") val authorization: String = ""
)

data class MyWhooshLoginResponse(
    @SerializedName("Success")      val success: Boolean?,
    @SerializedName("Message")      val message: String?,
    @SerializedName("WhooshId")     val whooshId: String?,
    @SerializedName("AccessToken")  val accessToken: String?,
    @SerializedName("RefreshToken") val refreshToken: String?
)

// ── Retrofit ─────────────────────────────────────────────────────────────────

interface MyWhooshApiService {

    @POST("http-service/api/login")
    suspend fun login(
        @Body request: MyWhooshLoginRequest
    ): Response<MyWhooshLoginResponse>

    /** Body {"page": n, "sortDate": "DESC"} → {"data": {"results": [...]}} */
    @POST
    suspend fun getActivities(
        @Url url: String,
        @Header("Authorization") token: String,
        @Header("User-ID") userId: String?,
        @Body body: JsonObject
    ): Response<JsonElement>

    /** Body {"fileId": "..."} → {"data": "<URL S3 presigned, valido ~60 s>"} */
    @POST
    suspend fun getDownloadUrl(
        @Url url: String,
        @Header("Authorization") token: String,
        @Header("User-ID") userId: String?,
        @Body body: JsonObject
    ): Response<JsonElement>

    /** Download FIT. Per gli URL S3 il token NON va inviato (S3 rifiuterebbe la richiesta). */
    @Streaming
    @GET
    suspend fun downloadFitFile(
        @Url url: String,
        @Header("Authorization") token: String?
    ): Response<ResponseBody>
}
