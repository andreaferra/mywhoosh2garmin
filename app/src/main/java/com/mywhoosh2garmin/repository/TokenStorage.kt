package com.mywhoosh2garmin.repository

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class TokenStorage(context: Context) {

    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs = EncryptedSharedPreferences.create(
        context,
        "mywhoosh2garmin_secure_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    // ── MyWhoosh ──────────────────────────────────────────────────────────────

    var myWhooshToken: String?
        get() = prefs.getString(KEY_MW_TOKEN, null)
        set(value) = prefs.edit().putString(KEY_MW_TOKEN, value).apply()

    var myWhooshWhooshId: String?
        get() = prefs.getString(KEY_MW_WHOOSH_ID, null)
        set(value) = prefs.edit().putString(KEY_MW_WHOOSH_ID, value).apply()

    /** ID dispositivo inviato al login MyWhoosh: generato una volta e poi sempre lo stesso. */
    val myWhooshDeviceId: String
        get() = prefs.getString(KEY_MW_DEVICE_ID, null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_MW_DEVICE_ID, it).apply()
        }

    // ── Strava (app API dell'utente + token OAuth) ─────────────────────────────

    var stravaClientId: String?
        get() = prefs.getString(KEY_STRAVA_CLIENT_ID, null)
        set(value) = prefs.edit().putString(KEY_STRAVA_CLIENT_ID, value).apply()

    var stravaClientSecret: String?
        get() = prefs.getString(KEY_STRAVA_CLIENT_SECRET, null)
        set(value) = prefs.edit().putString(KEY_STRAVA_CLIENT_SECRET, value).apply()

    var stravaAccessToken: String?
        get() = prefs.getString(KEY_STRAVA_ACCESS, null)
        set(value) = prefs.edit().putString(KEY_STRAVA_ACCESS, value).apply()

    var stravaRefreshToken: String?
        get() = prefs.getString(KEY_STRAVA_REFRESH, null)
        set(value) = prefs.edit().putString(KEY_STRAVA_REFRESH, value).apply()

    /** Scadenza dell'access token, secondi epoch. */
    var stravaExpiresAt: Long
        get() = prefs.getLong(KEY_STRAVA_EXPIRES, 0L)
        set(value) = prefs.edit().putLong(KEY_STRAVA_EXPIRES, value).apply()

    fun clearStravaTokens() {
        prefs.edit().remove(KEY_STRAVA_ACCESS).remove(KEY_STRAVA_REFRESH).remove(KEY_STRAVA_EXPIRES).apply()
    }

    // ── Garmin ──────────────────────────────────────────────────────────────

    /** displayName Garmin (serve ad alcuni endpoint delle statistiche), letto una volta e poi riusato. */
    var garminDisplayName: String?
        get() = prefs.getString(KEY_GARMIN_DISPLAY_NAME, null)
        set(value) = prefs.edit().putString(KEY_GARMIN_DISPLAY_NAME, value).apply()

    var garminAccessToken: String?
        get() = prefs.getString(KEY_GARMIN_ACCESS, null)
        set(value) = prefs.edit().putString(KEY_GARMIN_ACCESS, value).apply()

    var garminRefreshToken: String?
        get() = prefs.getString(KEY_GARMIN_REFRESH, null)
        set(value) = prefs.edit().putString(KEY_GARMIN_REFRESH, value).apply()

    var garminTokenExpiry: Long
        get() = prefs.getLong(KEY_GARMIN_EXPIRY, 0L)
        set(value) = prefs.edit().putLong(KEY_GARMIN_EXPIRY, value).apply()

    /** Client ID DI con cui è stato fatto lo scambio: il refresh deve usare lo stesso. */
    var garminClientId: String?
        get() = prefs.getString(KEY_GARMIN_CLIENT_ID, null)
        set(value) = prefs.edit().putString(KEY_GARMIN_CLIENT_ID, value).apply()

    // ── Sync state ────────────────────────────────────────────────────────────

    /** ID MyWhoosh (non il nome del file!) dell'ultima attività sincronizzata dal Worker. */
    var lastSyncedActivityId: String?
        get() = prefs.getString(KEY_LAST_ACTIVITY_ID, null)
        set(value) = prefs.edit().putString(KEY_LAST_ACTIVITY_ID, value).apply()

    var autoSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SYNC, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_SYNC, value).apply()

    /** Dichiara i FIT come registrati da un Garmin Edge, così contano nel Training Load. */
    var spoofGarminDevice: Boolean
        get() = prefs.getBoolean(KEY_SPOOF_GARMIN, true)
        set(value) = prefs.edit().putBoolean(KEY_SPOOF_GARMIN, value).apply()

    // ── Helpers ───────────────────────────────────────────────────────────────

    val isMyWhooshLoggedIn: Boolean
        get() = !myWhooshToken.isNullOrBlank()

    val isGarminLoggedIn: Boolean
        get() = !garminAccessToken.isNullOrBlank()

    fun isGarminTokenExpired(): Boolean {
        if (garminTokenExpiry == 0L) return true
        return System.currentTimeMillis() > garminTokenExpiry
    }

    fun clearMyWhoosh() {
        prefs.edit().remove(KEY_MW_TOKEN).remove(KEY_MW_WHOOSH_ID).apply()
    }

    fun clearGarmin() {
        prefs.edit()
            .remove(KEY_GARMIN_ACCESS)
            .remove(KEY_GARMIN_REFRESH)
            .remove(KEY_GARMIN_EXPIRY)
            .remove(KEY_GARMIN_CLIENT_ID)
            .remove(KEY_GARMIN_DISPLAY_NAME)
            .apply()
    }

    companion object {
        private const val KEY_MW_TOKEN         = "mw_token"
        private const val KEY_MW_WHOOSH_ID     = "mw_whoosh_id"
        private const val KEY_MW_DEVICE_ID     = "mw_device_id"
        private const val KEY_GARMIN_DISPLAY_NAME = "garmin_display_name"
        private const val KEY_STRAVA_CLIENT_ID     = "strava_client_id"
        private const val KEY_STRAVA_CLIENT_SECRET = "strava_client_secret"
        private const val KEY_STRAVA_ACCESS        = "strava_access"
        private const val KEY_STRAVA_REFRESH       = "strava_refresh"
        private const val KEY_STRAVA_EXPIRES       = "strava_expires_at"
        private const val KEY_GARMIN_ACCESS    = "garmin_access_token"
        private const val KEY_GARMIN_REFRESH   = "garmin_refresh_token"
        private const val KEY_GARMIN_EXPIRY    = "garmin_token_expiry"
        private const val KEY_GARMIN_CLIENT_ID = "garmin_client_id"
        private const val KEY_LAST_ACTIVITY_ID = "last_activity_id"
        private const val KEY_AUTO_SYNC        = "auto_sync_enabled"
        private const val KEY_SPOOF_GARMIN     = "spoof_garmin_device"
    }
}
