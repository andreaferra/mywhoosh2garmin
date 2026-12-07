package com.mywhoosh2garmin.win.core;

import com.mywhoosh2garmin.win.fit.FitDeviceSpoofer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Impostazioni non sensibili, in chiaro in settings.json. I token stanno in {@link SecretStore}.
 * I default dei campi valgono anche quando il file manca o non ha quel campo.
 */
public final class Settings {

    public static final int[] INTERVAL_CHOICES_HOURS = {1, 2, 3, 6, 12, 24};

    private boolean autoSync = false;
    private int intervalHours = 6;
    private boolean spoofGarminDevice = true;
    private int garminProductId = FitDeviceSpoofer.PRODUCT_EDGE_840;
    /** ID MyWhoosh dell'ultima attività caricata dalla sync automatica. */
    private String lastSyncedActivityId;
    private boolean startWithWindows = false;

    private transient Path file;

    public static Settings load() {
        return load(AppPaths.settingsFile());
    }

    public static Settings load(Path file) {
        Settings s = null;
        if (Files.exists(file)) {
            try {
                s = Json.GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Settings.class);
            } catch (IOException | RuntimeException e) {
                AppLog.warn("settings.json illeggibile, uso i valori predefiniti: " + e.getMessage());
            }
        }
        if (s == null) s = new Settings();
        s.file = file;
        s.intervalHours = normalizeInterval(s.intervalHours);
        return s;
    }

    public synchronized void save() {
        try {
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, Json.GSON.toJson(this), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            AppLog.error("Impossibile salvare le impostazioni: " + e.getMessage());
        }
    }

    static int normalizeInterval(int hours) {
        for (int c : INTERVAL_CHOICES_HOURS) if (c == hours) return hours;
        return 6;
    }

    // ── Getter/setter: ogni modifica viene salvata subito ─────────────────────

    public synchronized boolean isAutoSync() {
        return autoSync;
    }

    public synchronized void setAutoSync(boolean v) {
        autoSync = v;
        save();
    }

    public synchronized int getIntervalHours() {
        return intervalHours;
    }

    public synchronized void setIntervalHours(int v) {
        intervalHours = normalizeInterval(v);
        save();
    }

    public synchronized boolean isSpoofGarminDevice() {
        return spoofGarminDevice;
    }

    public synchronized void setSpoofGarminDevice(boolean v) {
        spoofGarminDevice = v;
        save();
    }

    public synchronized int getGarminProductId() {
        return garminProductId;
    }

    public synchronized String getLastSyncedActivityId() {
        return lastSyncedActivityId;
    }

    public synchronized void setLastSyncedActivityId(String v) {
        lastSyncedActivityId = v;
        save();
    }

    public synchronized boolean isStartWithWindows() {
        return startWithWindows;
    }

    public synchronized void setStartWithWindows(boolean v) {
        startWithWindows = v;
        save();
    }
}
