package com.mywhoosh2garmin.win.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Cartella dati dell'app: %APPDATA%\MyWhoosh2Garmin (override con -Dmw2g.home=...). */
public final class AppPaths {

    private AppPaths() {}

    public static Path home() {
        String override = System.getProperty("mw2g.home");
        Path dir;
        if (override != null && !override.isBlank()) {
            dir = Path.of(override);
        } else {
            String appData = System.getenv("APPDATA");
            dir = appData != null
                    ? Path.of(appData, "MyWhoosh2Garmin")
                    : Path.of(System.getProperty("user.home"), ".mywhoosh2garmin");
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("Impossibile creare la cartella dati " + dir, e);
        }
        return dir;
    }

    public static Path settingsFile() {
        return home().resolve("settings.json");
    }

    /** Token cifrati con DPAPI (legati al tuo utente Windows). */
    public static Path secretsFile() {
        return home().resolve("secrets.bin");
    }

    public static Path logFile() {
        return home().resolve("app.log");
    }

    public static Path lockFile() {
        return home().resolve("app.lock");
    }
}
