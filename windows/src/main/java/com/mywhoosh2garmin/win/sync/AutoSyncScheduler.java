package com.mywhoosh2garmin.win.sync;

import com.mywhoosh2garmin.win.core.AppLog;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Controllo periodico (equivalente di WorkManager su Android). Gira finché l'app è aperta,
 * anche con la finestra chiusa nell'area di notifica. Il primo controllo parte poco dopo l'avvio.
 */
public final class AutoSyncScheduler {

    private final ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "auto-sync");
        t.setDaemon(true);
        return t;
    });
    private final Runnable task;
    private final Duration firstDelay;
    private ScheduledFuture<?> future;
    private volatile Instant nextRun;
    private volatile Duration interval;

    public AutoSyncScheduler(Runnable task) {
        this(task, Duration.ofMinutes(1));
    }

    AutoSyncScheduler(Runnable task, Duration firstDelay) {
        this.task = task;
        this.firstDelay = firstDelay;
    }

    /** Attiva/disattiva o cambia intervallo. Riprogramma da zero. */
    public synchronized void apply(boolean enabled, int intervalHours) {
        apply(enabled, Duration.ofHours(intervalHours));
    }

    synchronized void apply(boolean enabled, Duration every) {
        if (future != null) {
            future.cancel(false);
            future = null;
        }
        nextRun = null;
        if (!enabled) return;
        interval = every;
        nextRun = Instant.now().plus(firstDelay);
        future = exec.scheduleWithFixedDelay(this::runOnce,
                firstDelay.toMillis(), every.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void runOnce() {
        try {
            task.run();
        } catch (Throwable t) {
            AppLog.error("Errore nel controllo automatico: " + t);
        } finally {
            Duration every = interval;
            synchronized (this) {
                if (future != null && every != null) nextRun = Instant.now().plus(every);
            }
        }
    }

    public Optional<Instant> nextRun() {
        return Optional.ofNullable(nextRun);
    }

    public void shutdown() {
        exec.shutdownNow();
    }
}
