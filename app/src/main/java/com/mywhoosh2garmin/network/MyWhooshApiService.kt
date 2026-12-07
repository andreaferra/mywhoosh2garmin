package com.mywhoosh2garmin.network

import com.google.gson.annotations.SerializedName
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

// ── Request bodies ──────────────────────────────────────────────────────────

data class MyWhooshLoginRequest(
    @SerializedName("UserName") val username: String,
    @SerializedName("Password") val password: String,
    @SerializedName("DeviceType") val deviceType: Int = 2  // Android
)

// ── Response bodies ──────────────────────────────────────────────────────────

data class MyWhooshLoginResponse(
    @SerializedName("WhooshId") val whooshId: String?,
    @SerializedName("Token") val token: String?,
    @SerializedName("ErrorMessage") val errorMessage: String?
)

data class MyWhooshRideLog(
    @SerializedName("Id") val id: String,
    @SerializedName("RideName") val name: String?,
    @SerializedName("StartTime") val startTime: Long,
    @SerializedName("Duration") val durationSeconds: Int,
    @SerializedName("Distance") val distanceMeters: Double,
    @SerializedName("AvgPower") val avgPower: Int?,
    @SerializedName("AvgHeartRate") val avgHeartRate: Int?,
    @SerializedName("FitFileUrl") val fitFileUrl: String?
)

data class MyWhooshRideLogsResponse(
    @SerializedName("RideLogs") val rideLogs: List<MyWhooshRideLog>?
)

// ── Retrofit interface ───────────────────────────────────────────────────────
// ATTENZIONE: endpoint e nomi dei campi derivano da documentazione non ufficiale
// della community e NON sono stati verificati con un account reale.

interface MyWhooshApiService {

    @POST("users/login")
    suspend fun login(
        @Body request: MyWhooshLoginRequest
    ): Response<MyWhooshLoginResponse>

    @GET("ridelogs")
    suspend fun getRideLogs(
        @Header("Authorization") token: String,
        @Query("whooshId") whooshId: String,
        @Query("pageSize") pageSize: Int = 10,
        @Query("pageIndex") pageIndex: Int = 0
    ): Response<MyWhooshRideLogsResponse>

    @Streaming
    @GET
    suspend fun downloadFitFile(
        @Url url: String,
        @Header("Authorization") token: String
    ): Response<ResponseBody>
}
