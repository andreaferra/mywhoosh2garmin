package com.mywhoosh2garmin.win.mywhoosh;

import com.google.gson.annotations.SerializedName;
import com.mywhoosh2garmin.win.core.Http;
import com.mywhoosh2garmin.win.core.Json;
import com.mywhoosh2garmin.win.core.SecretStore;
import com.mywhoosh2garmin.win.sync.ActivitySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Comparator;
import java.util.List;

/**
 * API MyWhoosh. ATTENZIONE: endpoint e nomi dei campi vengono da documentazione non ufficiale
 * della community e NON sono stati verificati con un account reale (come nella versione Android).
 */
public final class MyWhooshClient implements ActivitySource {

    private static final String BASE_URL = "https://services.mywhoosh.com/";

    private final SecretStore store;
    private final String baseUrl;

    public MyWhooshClient(SecretStore store) {
        this(store, BASE_URL);
    }

    public MyWhooshClient(SecretStore store, String baseUrl) {
        this.store = store;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }

    // ── Modelli JSON ─────────────────────────────────────────────────────────

    record LoginRequest(
            @SerializedName("UserName") String username,
            @SerializedName("Password") String password,
            @SerializedName("DeviceType") int deviceType) {
    }

    record LoginResponse(
            @SerializedName("WhooshId") String whooshId,
            @SerializedName("Token") String token,
            @SerializedName("ErrorMessage") String errorMessage) {
    }

    record RideLog(
            @SerializedName("Id") String id,
            @SerializedName("RideName") String name,
            @SerializedName("StartTime") long startTime,
            @SerializedName("Duration") int durationSeconds,
            @SerializedName("Distance") double distanceMeters,
            @SerializedName("AvgPower") Integer avgPower,
            @SerializedName("AvgHeartRate") Integer avgHeartRate,
            @SerializedName("FitFileUrl") String fitFileUrl) {
    }

    record RideLogsResponse(@SerializedName("RideLogs") List<RideLog> rideLogs) {
    }

    // ── Auth ─────────────────────────────────────────────────────────────────

    public void login(String email, String password) throws IOException {
        // DeviceType 2 = Android, come nell'app Android (valore per desktop non documentato)
        String body = Json.GSON.toJson(new LoginRequest(email, password, 2));
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "users/login"))
                .timeout(Http.REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = Http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) {
            throw new IOException("Login MyWhoosh fallito: errore server " + resp.statusCode());
        }
        LoginResponse r = Json.GSON.fromJson(resp.body(), LoginResponse.class);
        if (r == null || isBlank(r.token()) || isBlank(r.whooshId())) {
            throw new IOException(r != null && r.errorMessage() != null ? r.errorMessage() : "Login MyWhoosh fallito");
        }
        store.update(s -> {
            s.myWhooshToken = "Bearer " + r.token();
            s.myWhooshWhooshId = r.whooshId();
        });
    }

    public void logout() {
        store.clearMyWhoosh();
    }

    @Override
    public boolean isLoggedIn() {
        return store.isMyWhooshLoggedIn();
    }

    // ── Attività ─────────────────────────────────────────────────────────────

    /** Attività ordinate dalla più recente alla meno recente. */
    @Override
    public List<MyWhooshActivity> recentActivities(int pageSize) throws IOException {
        SecretStore.Secrets s = store.snapshot();
        if (isBlank(s.myWhooshToken) || isBlank(s.myWhooshWhooshId)) {
            throw new IOException("Non autenticato su MyWhoosh");
        }
        URI uri = URI.create(baseUrl + "ridelogs?whooshId=" + Http.enc(s.myWhooshWhooshId)
                + "&pageSize=" + pageSize + "&pageIndex=0");
        HttpRequest req = HttpRequest.newBuilder(uri)
                .timeout(Http.REQUEST_TIMEOUT)
                .header("Authorization", s.myWhooshToken)
                .GET()
                .build();
        HttpResponse<String> resp = Http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() == 401) {
            throw new IOException("Sessione MyWhoosh scaduta: rifai il login MyWhoosh");
        }
        if (resp.statusCode() / 100 != 2) {
            throw new IOException("Lista attività MyWhoosh: errore " + resp.statusCode());
        }
        RideLogsResponse r = Json.GSON.fromJson(resp.body(), RideLogsResponse.class);
        List<RideLog> logs = r != null && r.rideLogs() != null ? r.rideLogs() : List.of();
        return logs.stream()
                .filter(l -> l.id() != null)
                .map(l -> new MyWhooshActivity(
                        l.id(),
                        l.name() != null ? l.name() : "Attività MyWhoosh",
                        l.startTime(),
                        l.durationSeconds(),
                        l.distanceMeters(),
                        l.avgPower(),
                        l.avgHeartRate(),
                        l.fitFileUrl()))
                // Non ci si fida dell'ordine del server: la sync dipende da "più recente per prima"
                .sorted(Comparator.comparingLong(MyWhooshActivity::startTime).reversed())
                .toList();
    }

    @Override
    public byte[] downloadFit(MyWhooshActivity activity) throws IOException {
        SecretStore.Secrets s = store.snapshot();
        if (isBlank(s.myWhooshToken)) throw new IOException("Non autenticato su MyWhoosh");
        if (isBlank(activity.fitFileUrl())) throw new IOException("URL file FIT non disponibile");

        HttpRequest req = HttpRequest.newBuilder(URI.create(activity.fitFileUrl()))
                .timeout(Http.REQUEST_TIMEOUT)
                .header("Authorization", s.myWhooshToken)
                .GET()
                .build();
        HttpResponse<byte[]> resp = Http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() / 100 != 2) throw new IOException("Download FIT fallito: " + resp.statusCode());
        if (resp.body() == null || resp.body().length == 0) throw new IOException("File FIT vuoto");
        return resp.body();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
