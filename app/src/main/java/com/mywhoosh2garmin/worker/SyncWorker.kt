package com.mywhoosh2garmin.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import com.mywhoosh2garmin.MainActivity
import com.mywhoosh2garmin.model.MyWhooshActivity
import com.mywhoosh2garmin.processor.FitFileProcessor
import com.mywhoosh2garmin.repository.GarminRepository
import com.mywhoosh2garmin.repository.MyWhooshRepository
import com.mywhoosh2garmin.repository.TokenStorage
import java.util.concurrent.TimeUnit

/**
 * Worker periodico:
 * 1. Legge le ultime attività MyWhoosh (ordinate dalla più recente)
 * 2. Individua quelle successive all'ultima sincronizzata
 * 3. Per ognuna (dalla più vecchia): download FIT → fix → upload Garmin
 * 4. Notifica l'esito
 *
 * Se la sessione Garmin è scaduta (refresh token non più valido) il login nella WebView non è
 * automatizzabile: si mostra una notifica che chiede di aprire l'app.
 */
class SyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val myWhooshRepo = MyWhooshRepository(context)
    private val garminRepo   = GarminRepository(context)
    private fun fitProcessor() = FitFileProcessor(spoofGarminDevice = storage.spoofGarminDevice)
    private val storage      = TokenStorage(context)

    override suspend fun doWork(): Result {
        if (!storage.isMyWhooshLoggedIn || !storage.isGarminLoggedIn) {
            return Result.success() // l'utente non ha (più) fatto login: niente da fare
        }

        val refresh = garminRepo.refreshTokenIfNeeded()
        if (refresh.isFailure) {
            if (!storage.isGarminLoggedIn) {
                // refreshTokenIfNeeded ha cancellato il token: serve un nuovo login manuale
                showNotification(
                    title   = "MyWhoosh2Garmin — Azione richiesta",
                    message = "La sessione Garmin è scaduta. Apri l'app per effettuare nuovamente il login.",
                    isError = true
                )
                return Result.success() // niente retry: serve l'utente
            }
            return Result.retry() // errore temporaneo (rete/server): backoff esponenziale
        }

        val listResult = myWhooshRepo.getRecentActivities(pageSize = 10)
        val activities = listResult.getOrNull() ?: return Result.retry() // già ordinate: più recente per prima
        if (activities.isEmpty()) return Result.success()

        val toSync = activitiesToSync(activities, storage.lastSyncedActivityId)
        if (toSync.isEmpty()) return Result.success() // nessuna novità

        var syncCount = 0
        var lastError: String? = null

        // Dalla più vecchia alla più recente: il puntatore avanza solo in ordine.
        for (activity in toSync.asReversed()) {
            val outcome = syncOne(activity)
            when {
                outcome.isSuccess -> {
                    syncCount++
                    storage.lastSyncedActivityId = activity.id
                }
                outcome.exceptionOrNull()?.message == GarminRepository.DUPLICATE_MESSAGE -> {
                    storage.lastSyncedActivityId = activity.id // già su Garmin: avanza senza notificare errore
                }
                else -> {
                    lastError = outcome.exceptionOrNull()?.message
                    break // non saltare un'attività fallita: al prossimo giro si riparte da qui
                }
            }
        }

        when {
            lastError != null -> showNotification(
                title   = "MyWhoosh2Garmin — Errore",
                message = if (syncCount > 0) "$syncCount sincronizzate, poi errore: $lastError" else lastError,
                isError = true
            )
            syncCount > 0 -> showNotification(
                title   = "MyWhoosh2Garmin",
                message = "$syncCount ${if (syncCount == 1) "attività sincronizzata" else "attività sincronizzate"} su Garmin Connect ✓"
            )
        }

        return if (lastError != null && syncCount == 0) Result.retry() else Result.success()
    }

    /**
     * Attività da caricare, dalla più recente alla meno recente.
     *  - nessun puntatore: solo l'ultima
     *  - puntatore = più recente: nulla
     *  - puntatore trovato più in basso: tutto ciò che sta sopra
     *  - puntatore NON trovato nella finestra: tutta la finestra (i duplicati li scarta Garmin con 409)
     */
    private fun activitiesToSync(
        activities: List<MyWhooshActivity>,
        lastSyncedId: String?
    ): List<MyWhooshActivity> {
        if (lastSyncedId == null) return activities.take(1)
        val index = activities.indexOfFirst { it.id == lastSyncedId }
        return when {
            index == 0 -> emptyList()
            index > 0  -> activities.subList(0, index)
            else       -> activities
        }
    }

    /** Download → fix FIT → upload per una singola attività. Ripulisce sempre i file temporanei. */
    private suspend fun syncOne(activity: MyWhooshActivity): kotlin.Result<String> {
        val download = myWhooshRepo.downloadFitFile(activity)
        val rawFit = download.getOrNull()
            ?: return kotlin.Result.failure(download.exceptionOrNull() ?: Exception("Download fallito"))

        val processed = fitProcessor().process(rawFit, applicationContext.cacheDir)
        val fix = processed.getOrNull()
        if (fix == null) {
            rawFit.delete()
            return kotlin.Result.failure(processed.exceptionOrNull() ?: Exception("Elaborazione FIT fallita"))
        }

        val upload = garminRepo.uploadFitFile(fix.outputFile)
        rawFit.delete()
        fix.outputFile.delete()
        return upload
    }

    // ── Notifiche ────────────────────────────────────────────────────────────

    private fun showNotification(title: String, message: String?, isError: Boolean = false) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sincronizzazione automatica",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply { description = "Notifiche sync MyWhoosh → Garmin" }
        nm.createNotificationChannel(channel)

        val openIntent = PendingIntent.getActivity(
            applicationContext, 0,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(if (isError) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()

        nm.notify(NOTIFICATION_ID, notification)
    }

    // ── Pianificazione ───────────────────────────────────────────────────────

    companion object {
        const val CHANNEL_ID      = "mywhoosh2garmin_sync"
        const val NOTIFICATION_ID = 1001
        const val WORK_NAME       = "mywhoosh2garmin_periodic_sync"
        const val DEFAULT_INTERVAL_HOURS = 6L

        /** Schedula il Worker. KEEP: non resetta il timer se già pianificato. */
        fun schedule(context: Context, intervalHours: Long = DEFAULT_INTERVAL_HOURS) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<SyncWorker>(intervalHours, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        /** Sincronizzazione immediata una-tantum (utile per test). */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
