package com.mywhoosh2garmin.network

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object RetrofitClient {

    private const val MYWHOOSH_BASE_URL  = "https://services.mywhoosh.com/"
    private const val GARMIN_DIAUTH_URL  = "https://diauth.garmin.com/"
    private const val GARMIN_CONNECT_URL = "https://connectapi.garmin.com/"

    /** Header che identificano l'app Android Garmin, richiesti dalle API DI/upload. */
    private class GarminHeadersInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request().newBuilder()
                .header("User-Agent", GARMIN_USER_AGENT)
                .header("x-garmin-user-agent", GARMIN_X_USER_AGENT)
                .header("x-garmin-paired-app-version", "10861")
                .header("x-garmin-client-platform", "Android")
                .header("x-app-ver", "10861")
                .header("x-lang", "en")
                .header("x-gcexperience", "GC5")
                .build()
            return chain.proceed(request)
        }
    }

    private fun buildOkHttp(garmin: Boolean): OkHttpClient {
        // BASIC: solo riga di richiesta e codice di risposta. Mai BODY, perché
        // loggherebbe password (login MyWhoosh) e token. Authorization è oscurato.
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
            redactHeader("Authorization")
        }
        return OkHttpClient.Builder()
            .apply { if (garmin) addInterceptor(GarminHeadersInterceptor()) }
            .addInterceptor(logging)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    // ── MyWhoosh ──────────────────────────────────────────────────────────────

    val myWhooshApi: MyWhooshApiService by lazy {
        Retrofit.Builder()
            .baseUrl(MYWHOOSH_BASE_URL)
            .client(buildOkHttp(garmin = false))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(MyWhooshApiService::class.java)
    }

    // ── Garmin DI Auth ────────────────────────────────────────────────────────

    val garminDiAuthApi: GarminDiAuthService by lazy {
        Retrofit.Builder()
            .baseUrl(GARMIN_DIAUTH_URL)
            .client(buildOkHttp(garmin = true))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(GarminDiAuthService::class.java)
    }

    // ── Garmin Upload ─────────────────────────────────────────────────────────

    val stravaApi: StravaApiService by lazy {
        Retrofit.Builder()
            .baseUrl(STRAVA_BASE_URL)
            .client(buildOkHttp(garmin = false))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(StravaApiService::class.java)
    }

    val garminDataApi: GarminDataService by lazy {
        Retrofit.Builder()
            .baseUrl(GARMIN_CONNECT_URL)
            .client(buildOkHttp(garmin = true))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(GarminDataService::class.java)
    }

    val garminUploadApi: GarminUploadService by lazy {
        Retrofit.Builder()
            .baseUrl(GARMIN_CONNECT_URL)
            .client(buildOkHttp(garmin = true))
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(GarminUploadService::class.java)
    }
}
