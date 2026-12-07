package com.mywhoosh2garmin.win.core;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Avvio automatico con Windows: un file .cmd nella cartella Esecuzione automatica dell'utente
 * (%APPDATA%\Microsoft\Windows\Start Menu\Programs\Startup). Niente registro, facile da togliere a mano.
 */
public final class WindowsStartup {

    private static final String FILE_NAME = "MyWhoosh2Garmin.cmd";

    private WindowsStartup() {}

    public static boolean isSupported() {
        return System.getenv("APPDATA") != null
                && System.getProperty("os.name", "").toLowerCase().startsWith("windows")
                && currentJar().isPresent();
    }

    public static void enable() throws IOException {
        Path jar = currentJar().orElseThrow(() -> new IOException(
                "Avvio automatico disponibile solo lanciando il .jar (non da IDE o mvn javafx:run)"));
        Path javaw = Path.of(System.getProperty("java.home"), "bin", "javaw.exe");
        String exe = Files.exists(javaw) ? javaw.toString() : "javaw";
        String content = "@echo off\r\n"
                + "start \"\" \"" + exe + "\" -jar \"" + jar + "\" --minimized\r\n";
        Files.createDirectories(startupDir());
        Files.writeString(startupDir().resolve(FILE_NAME), content, StandardCharsets.UTF_8);
    }

    public static void disable() throws IOException {
        Files.deleteIfExists(startupDir().resolve(FILE_NAME));
    }

    private static Path startupDir() {
        return Path.of(System.getenv("APPDATA"), "Microsoft", "Windows", "Start Menu", "Programs", "Startup");
    }

    /** Percorso del .jar in esecuzione, se l'app è stata avviata da un jar. */
    static Optional<Path> currentJar() {
        try {
            Path p = Path.of(WindowsStartup.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return p.toString().toLowerCase().endsWith(".jar") ? Optional.of(p.toAbsolutePath()) : Optional.empty();
        } catch (URISyntaxException | RuntimeException e) {
            return Optional.empty();
        }
    }
}
