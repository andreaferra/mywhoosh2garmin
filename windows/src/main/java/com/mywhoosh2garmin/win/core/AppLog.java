package com.mywhoosh2garmin.win.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Registro attività: ultime voci in memoria (per la UI) + file app.log nella cartella dati.
 * Non scrivere MAI password o token nei messaggi.
 */
public final class AppLog {

    public enum Level { INFO, WARN, ERROR }

    public record Entry(LocalDateTime time, Level level, String message) {
        public String format() {
            return time.format(FMT) + "  " + level + "  " + message;
        }
    }

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_RECENT = 300;
    private static final long MAX_FILE_BYTES = 1_000_000;

    private static final Deque<Entry> RECENT = new ArrayDeque<>();
    private static final List<Consumer<Entry>> LISTENERS = new CopyOnWriteArrayList<>();

    private AppLog() {}

    public static void info(String message) {
        log(Level.INFO, message);
    }

    public static void warn(String message) {
        log(Level.WARN, message);
    }

    public static void error(String message) {
        log(Level.ERROR, message);
    }

    public static List<Entry> recent() {
        synchronized (RECENT) {
            return new ArrayList<>(RECENT);
        }
    }

    public static void addListener(Consumer<Entry> listener) {
        LISTENERS.add(listener);
    }

    private static void log(Level level, String message) {
        Entry e = new Entry(LocalDateTime.now(), level, message);
        synchronized (RECENT) {
            RECENT.addLast(e);
            while (RECENT.size() > MAX_RECENT) RECENT.removeFirst();
            writeToFile(e);
        }
        for (Consumer<Entry> l : LISTENERS) {
            try {
                l.accept(e);
            } catch (RuntimeException ignored) {
                // un listener rotto non deve bloccare il log
            }
        }
    }

    private static void writeToFile(Entry e) {
        try {
            Path file = AppPaths.logFile();
            if (Files.exists(file) && Files.size(file) > MAX_FILE_BYTES) {
                Files.move(file, file.resolveSibling("app.log.1"), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(file, e.format() + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ignored) {
            // il log su file è best-effort
        }
    }
}
