package com.mywhoosh2garmin.win.sync;

import com.mywhoosh2garmin.win.core.AppLog;
import com.mywhoosh2garmin.win.core.Settings;
import com.mywhoosh2garmin.win.fit.FitFileProcessor;
import com.mywhoosh2garmin.win.mywhoosh.MyWhooshActivity;

import java.io.IOException;
import java.util.List;

/**
 * Download → fix FIT → upload. Stessa logica di SyncWorker / MainViewModel della versione Android.
 * I metodi sono synchronized: sync manuale e automatica non girano mai insieme.
 */
public final class SyncService {

    /** Esito di una sincronizzazione, pensato per notifiche e registro. */
    public record Report(int synced, int alreadyPresent, String error, boolean garminLoginRequired, String skippedReason) {

        static Report skipped(String reason) {
            return new Report(0, 0, null, false, reason);
        }

        public boolean hasError() {
            return error != null;
        }

        public String summary() {
            if (skippedReason != null) return skippedReason;
            if (garminLoginRequired) return "Sessione Garmin scaduta: apri l'app e rifai il login Garmin";
            String done = synced == 1 ? "1 attività sincronizzata" : synced + " attività sincronizzate";
            if (error != null) return synced > 0 ? done + ", poi errore: " + error : error;
            if (synced == 0 && alreadyPresent > 0) return "Attività già presente su Garmin Connect";
            if (synced == 0) return "Nessuna nuova attività";
            return done + " su Garmin Connect ✓";
        }
    }

    private static final int WINDOW = 10;

    private final ActivitySource source;
    private final ActivityUploader uploader;
    private final Settings settings;

    public SyncService(ActivitySource source, ActivityUploader uploader, Settings settings) {
        this.source = source;
        this.uploader = uploader;
        this.settings = settings;
    }

    /**
     * Sincronizzazione automatica: tutte le attività successive all'ultima caricata,
     * dalla più vecchia alla più recente. Il puntatore avanza solo in ordine; un errore ferma il giro
     * (al prossimo si riparte da lì, senza saltare attività).
     */
    public synchronized Report syncNew() {
        Report pre = preconditions();
        if (pre != null) return pre;

        List<MyWhooshActivity> activities;
        try {
            activities = source.recentActivities(WINDOW);
        } catch (IOException e) {
            return error(0, 0, "Lista attività MyWhoosh: " + e.getMessage());
        }
        List<MyWhooshActivity> toSync = activitiesToSync(activities, settings.getLastSyncedActivityId());
        if (toSync.isEmpty()) return new Report(0, 0, null, false, null);

        int synced = 0;
        int present = 0;
        for (int i = toSync.size() - 1; i >= 0; i--) {
            MyWhooshActivity a = toSync.get(i);
            try {
                syncOne(a);
                synced++;
            } catch (DuplicateActivityException e) {
                present++; // già su Garmin: avanza senza segnalare errore
                AppLog.info("Già presente su Garmin: " + a.name());
            } catch (SessionExpiredException e) {
                AppLog.warn(e.getMessage());
                return new Report(synced, present, null, true, null);
            } catch (IOException e) {
                return error(synced, present, a.name() + ": " + e.getMessage());
            }
            settings.setLastSyncedActivityId(a.id());
        }
        return new Report(synced, present, null, false, null);
    }

    /** Sincronizzazione manuale dell'ultima attività. Non sposta il puntatore della sync automatica. */
    public synchronized Report syncLatest() {
        Report pre = preconditions();
        if (pre != null) return pre;
        try {
            List<MyWhooshActivity> activities = source.recentActivities(WINDOW);
            if (activities.isEmpty()) return Report.skipped("Nessuna attività su MyWhoosh");
            syncOne(activities.get(0));
            return new Report(1, 0, null, false, null);
        } catch (DuplicateActivityException e) {
            return new Report(0, 1, null, false, null);
        } catch (SessionExpiredException e) {
            AppLog.warn(e.getMessage());
            return new Report(0, 0, null, true, null);
        } catch (IOException e) {
            return error(0, 0, e.getMessage());
        }
    }

    private Report preconditions() {
        if (!source.isLoggedIn() || !uploader.isLoggedIn()) {
            return Report.skipped("Collega sia MyWhoosh sia Garmin per sincronizzare");
        }
        try {
            uploader.ensureSession();
        } catch (SessionExpiredException e) {
            AppLog.warn(e.getMessage());
            return new Report(0, 0, null, true, null);
        } catch (IOException e) {
            return error(0, 0, e.getMessage()); // temporaneo: si riprova al prossimo giro
        }
        return null;
    }

    private void syncOne(MyWhooshActivity a) throws IOException {
        byte[] raw = source.downloadFit(a);
        FitFileProcessor.ProcessResult fix = new FitFileProcessor(
                true, settings.isSpoofGarminDevice(), settings.getGarminProductId()).process(raw);
        for (String note : fix.notes()) AppLog.info("[" + a.name() + "] " + note);
        String id = uploader.upload(fix.bytes(), "mywhoosh_" + safeName(a.id()) + ".fit");
        AppLog.info("Caricata su Garmin: " + a.name() + " (ID " + id + ")");
    }

    private static Report error(int synced, int present, String message) {
        AppLog.error(message);
        return new Report(synced, present, message, false, null);
    }

    private static String safeName(String id) {
        return id.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /**
     * Attività da caricare, dalla più recente alla meno recente.
     *  - nessun puntatore: solo l'ultima
     *  - puntatore = più recente: nulla
     *  - puntatore trovato più in basso: tutto ciò che sta sopra
     *  - puntatore NON trovato nella finestra: tutta la finestra (i duplicati li scarta Garmin con 409)
     */
    public static List<MyWhooshActivity> activitiesToSync(List<MyWhooshActivity> activities, String lastSyncedId) {
        if (activities.isEmpty()) return List.of();
        if (lastSyncedId == null) return activities.subList(0, 1);
        int index = -1;
        for (int i = 0; i < activities.size(); i++) {
            if (activities.get(i).id().equals(lastSyncedId)) {
                index = i;
                break;
            }
        }
        if (index == 0) return List.of();
        if (index > 0) return activities.subList(0, index);
        return activities;
    }
}
