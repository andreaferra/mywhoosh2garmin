package com.mywhoosh2garmin.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.mywhoosh2garmin.MainActivity
import com.mywhoosh2garmin.repository.TokenStorage
import com.mywhoosh2garmin.worker.SyncWorker

/**
 * Richiesta di sincronizzazione da un'altra app (es. Hybrid Coach): azione
 * "com.mywhoosh2garmin.action.SYNC_NOW". Non mostra schermate: avvia subito la stessa
 * sincronizzazione del worker periodico (MyWhoosh → Garmin Connect) e si chiude.
 * Se manca un login, apre l'app perché solo l'utente può farlo.
 *
 * È "exported" (avviabile da altre app) di proposito: può solo far partire la sync dei
 * dati dell'utente stesso, non legge né restituisce nulla.
 */
class SyncRequestActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val storage = TokenStorage(this)
        if (storage.isMyWhooshLoggedIn && storage.isGarminLoggedIn) {
            SyncWorker.runNow(this)
            Toast.makeText(this, "MyWhoosh2Garmin: sincronizzazione avviata", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "MyWhoosh2Garmin: accedi a MyWhoosh e Garmin per sincronizzare", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }

    companion object {
        const val ACTION_SYNC_NOW = "com.mywhoosh2garmin.action.SYNC_NOW"
    }
}
