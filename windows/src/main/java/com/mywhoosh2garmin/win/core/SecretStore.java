package com.mywhoosh2garmin.win.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/**
 * Token MyWhoosh e Garmin, salvati cifrati in secrets.bin (DPAPI su Windows).
 * Equivalente di TokenStorage (EncryptedSharedPreferences) della versione Android.
 */
public final class SecretStore {

    /** Contenuto del file. Le stringhe Authorization sono salvate già con "Bearer ". */
    public static final class Secrets {
        public String myWhooshToken;
        public String myWhooshWhooshId;
        public String garminAccessToken;
        public String garminRefreshToken;
        public long garminTokenExpiry;
        public String garminClientId;

        Secrets copy() {
            Secrets c = new Secrets();
            c.myWhooshToken = myWhooshToken;
            c.myWhooshWhooshId = myWhooshWhooshId;
            c.garminAccessToken = garminAccessToken;
            c.garminRefreshToken = garminRefreshToken;
            c.garminTokenExpiry = garminTokenExpiry;
            c.garminClientId = garminClientId;
            return c;
        }
    }

    private final Path file;
    private final DataProtector protector;
    private Secrets secrets;

    public SecretStore() {
        this(AppPaths.secretsFile(), DataProtector.forCurrentOs());
    }

    public SecretStore(Path file, DataProtector protector) {
        this.file = file;
        this.protector = protector;
        this.secrets = load();
    }

    private Secrets load() {
        if (!Files.exists(file)) return new Secrets();
        try {
            byte[] clear = protector.unprotect(Files.readAllBytes(file));
            Secrets s = Json.GSON.fromJson(new String(clear, StandardCharsets.UTF_8), Secrets.class);
            return s != null ? s : new Secrets();
        } catch (IOException | RuntimeException e) {
            // es. file copiato da un altro utente/PC: DPAPI non lo decifra
            AppLog.warn("Token salvati non leggibili, serve un nuovo login (" + e.getClass().getSimpleName() + ")");
            return new Secrets();
        }
    }

    /** Copia del contenuto attuale (sola lettura). */
    public synchronized Secrets snapshot() {
        return secrets.copy();
    }

    /** Modifica e salva subito. */
    public synchronized void update(Consumer<Secrets> change) {
        Secrets next = secrets.copy();
        change.accept(next);
        persist(next);
        secrets = next;
    }

    private void persist(Secrets s) {
        try {
            byte[] clear = Json.GSON.toJson(s).getBytes(StandardCharsets.UTF_8);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, protector.protect(clear));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new IllegalStateException("Impossibile salvare i token: " + e.getMessage(), e);
        }
    }

    public synchronized boolean isMyWhooshLoggedIn() {
        return notBlank(secrets.myWhooshToken) && notBlank(secrets.myWhooshWhooshId);
    }

    public synchronized boolean isGarminLoggedIn() {
        return notBlank(secrets.garminAccessToken);
    }

    public synchronized boolean isGarminTokenExpired() {
        return secrets.garminTokenExpiry == 0L || System.currentTimeMillis() > secrets.garminTokenExpiry;
    }

    public void clearMyWhoosh() {
        update(s -> {
            s.myWhooshToken = null;
            s.myWhooshWhooshId = null;
        });
    }

    public void clearGarmin() {
        update(s -> {
            s.garminAccessToken = null;
            s.garminRefreshToken = null;
            s.garminTokenExpiry = 0L;
            s.garminClientId = null;
        });
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
