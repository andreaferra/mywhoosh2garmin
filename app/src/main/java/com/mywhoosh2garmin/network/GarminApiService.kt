package com.mywhoosh2garmin.network

import com.google.gson.annotations.SerializedName
import okhttp3.MultipartBody
import retrofit2.Response
import retrofit2.http.*

// ── Modelli risposta ─────────────────────────────────────────────────────────

data class GarminDiTokenResponse(
    @SerializedName("access_token")  val accessToken: String?,
    @SerializedName("refresh_token") val refreshToken: String?,
    @SerializedName("expires_in")    val expiresIn: Long?,
    @SerializedName("token_type")    val tokenType: String?,
    @SerializedName("scope")         val scope: String?
)

data class GarminUploadResponse(
    @SerializedName("detailedImportResult") val detailedImportResult: GarminImportResult?
)

data class GarminImportResult(
    @SerializedName("uploadId")   val uploadId: Long?,
    @SerializedName("successes")  val successes: List<GarminActivitySuccess>?,
    @SerializedName("failures")   val failures: List<GarminFailure>?
)

data class GarminActivitySuccess(
    @SerializedName("internalId") val internalId: Long?,
    @SerializedName("externalId") val externalId: String?
)

data class GarminFailure(
    @SerializedName("internalId") val internalId: Long?,
    @SerializedName("messages")   val messages: List<GarminMessage>?
)

data class GarminMessage(
    @SerializedName("content") val content: String?,
    @SerializedName("code")    val code: Int?
)

// ── DI Auth service (diauth.garmin.com) ─────────────────────────────────────
// Gli header di app Android (User-Agent, x-garmin-*) sono aggiunti da un interceptor
// in RetrofitClient, non per singola chiamata.

interface GarminDiAuthService {

    /**
     * Scambia il service ticket con un DI Bearer token.
     * Authorization: Basic base64("<clientId>:")  (password vuota)
     */
    @FormUrlEncoded
    @POST("di-oauth2-service/oauth/token")
    suspend fun exchangeServiceTicket(
        @Header("Authorization") basicAuth: String,
        @Field("client_id")      clientId: String,
        @Field("service_ticket") serviceTicket: String,
        @Field("grant_type")     grantType: String = DI_GRANT_TYPE_SERVICE_TICKET,
        @Field("service_url")    serviceUrl: String = GARMIN_SERVICE_URL
    ): Response<GarminDiTokenResponse>

    /**
     * Rinnova l'access token. Il client_id DEVE essere lo stesso usato nello scambio.
     */
    @FormUrlEncoded
    @POST("di-oauth2-service/oauth/token")
    suspend fun refreshToken(
        @Header("Authorization") basicAuth: String,
        @Field("client_id")      clientId: String,
        @Field("refresh_token")  refreshToken: String,
        @Field("grant_type")     grantType: String = "refresh_token"
    ): Response<GarminDiTokenResponse>
}

// ── Upload service (connectapi.garmin.com) ───────────────────────────────────

/** Letture JSON da connectapi.garmin.com (statistiche). Percorsi relativi al base URL. */
interface GarminDataService {
    @GET
    suspend fun getJson(
        @Url path: String,
        @Header("Authorization") bearerToken: String,
        @QueryMap params: Map<String, String> = emptyMap()
    ): Response<com.google.gson.JsonElement>
}

interface GarminUploadService {

    @Multipart
    @POST("upload-service/upload/.fit")
    suspend fun uploadFitFile(
        @Header("Authorization") bearerToken: String,
        @Header("NK")            nk: String = "NT",
        @Part file: MultipartBody.Part
    ): Response<GarminUploadResponse>
}

// ── Costanti ─────────────────────────────────────────────────────────────────

/**
 * Client ID DI provati in ordine. Il primo è confermato da fonti pubbliche; gli altri due
 * sono varianti precedenti (nomi completi dedotti da fonti che li abbreviano): se Garmin
 * rifiuta il primo, si prova il successivo.
 */
val GARMIN_DI_CLIENT_IDS = listOf(
    "GARMIN_CONNECT_MOBILE_ANDROID_DI_2025Q2",
    "GARMIN_CONNECT_MOBILE_ANDROID_DI_2024Q4",
    "GARMIN_CONNECT_MOBILE_ANDROID_DI"
)

const val DI_GRANT_TYPE_SERVICE_TICKET =
    "https://connectapi.garmin.com/di-oauth2-service/oauth/grant/service_ticket"

const val GARMIN_SERVICE_URL = "https://mobile.integration.garmin.com/gcm/android"

const val GARMIN_USER_AGENT = "GCM-Android-5.23"
const val GARMIN_X_USER_AGENT =
    "com.garmin.android.apps.connectmobile/5.23; ; Google/sdk_gphone64_arm64/google; Android/33; Dalvik/2.1.0"

/** Pagina di login Garmin mostrata nella WebView. */
const val GARMIN_WEBVIEW_LOGIN_URL =
    "https://sso.garmin.com/mobile/sso/en_US/sign-in" +
        "?clientId=GCM_ANDROID_DARK" +
        "&service=" + GARMIN_SERVICE_URL

/** Prefisso dell'eventuale redirect finale (fallback: il ticket normalmente arriva dal JSON di login). */
const val GARMIN_REDIRECT_PREFIX = GARMIN_SERVICE_URL
