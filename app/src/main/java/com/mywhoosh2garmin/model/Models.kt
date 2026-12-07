package com.mywhoosh2garmin.model

data class AuthToken(
    val token: String,
    val refreshToken: String? = null,
    val expiresIn: Long? = null
)

data class MyWhooshActivity(
    val id: String,
    val name: String,
    val startTime: Long,
    val durationSeconds: Int,
    val distanceMeters: Double,
    val avgPowerWatts: Int?,
    val avgHeartRate: Int?,
    val fitFileUrl: String?,
    /** ID del file attività: si scambia con un URL S3 temporaneo (download-activity-file). */
    val fileId: String? = null
)

data class SyncResult(
    val success: Boolean,
    val message: String,
    val activityName: String? = null
)

sealed class UiState<out T> {
    object Idle : UiState<Nothing>()
    object Loading : UiState<Nothing>()
    data class Success<T>(val data: T) : UiState<T>()
    data class Error(val message: String) : UiState<Nothing>()
}
