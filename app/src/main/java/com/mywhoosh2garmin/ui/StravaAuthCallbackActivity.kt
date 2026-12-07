package com.mywhoosh2garmin.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.mywhoosh2garmin.MainActivity

/**
 * Riceve il ritorno dal login Strava (mywhoosh2garmin://localhost/strava?code=…) e lo passa
 * a MainActivity, che completa lo scambio del codice. Nessuna interfaccia.
 */
class StravaAuthCallbackActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_STRAVA_CALLBACK, true)
                .putExtra(EXTRA_STRAVA_CODE, uri?.getQueryParameter("code"))
                .putExtra(EXTRA_STRAVA_ERROR, uri?.getQueryParameter("error"))
        )
        finish()
    }

    companion object {
        const val EXTRA_STRAVA_CALLBACK = "strava_callback"
        const val EXTRA_STRAVA_CODE = "strava_code"
        const val EXTRA_STRAVA_ERROR = "strava_error"
    }
}
