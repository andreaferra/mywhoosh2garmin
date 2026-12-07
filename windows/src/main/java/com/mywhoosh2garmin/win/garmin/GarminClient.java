package com.mywhoosh2garmin.win.garmin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.annotations.SerializedName;
import com.mywhoosh2garmin.win.core.Http;
import com.mywhoosh2garmin.win.core.Json;
import com.mywhoosh2garmin.win.core.SecretStore;
import com.mywhoosh2garmin.win.sync.ActivityUploader;
import com.mywhoosh2garmin.win.sync.DuplicateActivityException;
import com.mywhoosh2garmin.win.sync.SessionExpiredException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Garmin Connect (API non ufficiale): service ticket → token DI, refresh, upload FIT.
 *
 * Flusso:
 * 1. [UI] GarminLoginWindow → login nella WebView → serviceTicketId
 * 2. exchangeServiceTicket() → POST diauth.garmin.com → DI Bearer token
 * 3. upload() → POST connectapi.garmin.com con il Bearer token
 *
 * Il service ticket scade in pochi secondi: lo scambio va fatto subito.
 */
public final class GarminClient implements ActivityUploader {

    private final SecretStore store;
    private final String tokenUrl;
    private final String uploadUrl;

    public GarminClient(SecretStore store) {
        this(store, GarminConstants.DI_TOKEN_URL, GarminConstants.UPLOAD_URL);
    }

    /** URL sostituibili solo per i test con un server finto. */
    GarminClient(SecretStore store, String tokenUrl, String uploadUrl) {
        this.store = store;
        this.tokenUrl = tokenUrl;
        this.uploadUrl = uploadUrl;
    }

    record DiTokenResponse(
            @SerializedName("access_token") String accessToken,
            @SerializedName("refresh_token") String refreshToken,
            @SerializedName("expires_in") Long expiresIn) {
    }

    // ── Auth ─────────────────────────────────────────────────────────────────

    public void exchangeServiceTicket(String serviceTicket) throws IOException {
        if (!ServiceTickets.isValid(serviceTicket)) throw new IOException("Service ticket in formato inatteso");
        String lastError = "Scambio ticket fallito";

        // Prova i client ID in ordine: i 4xx indicano un client ID non accettato.
        for (String clientId : GarminConstants.DI_CLIENT_IDS) {
            Map<String, String> form = new LinkedHashMap<>();
            form.put("client_id", clientId);
            form.put("service_ticket", serviceTicket);
            form.put("grant_type", GarminConstants.DI_GRANT_TYPE_SERVICE_TICKET);
            form.put("service_url", GarminConstants.SERVICE_URL);

            HttpResponse<String> resp = postToken(clientId, form);
            if (resp.statusCode() / 100 == 2) {
                if (!saveTokens(resp.body(), clientId, null)) throw new IOException("Token DI non ricevuto da Garmin");
                return;
            }
            lastError = "Scambio ticket fallito (" + resp.statusCode() + "): " + Http.snippet(resp.body());
            if (resp.statusCode() < 400 || resp.statusCode() > 499) break; // errore server: inutile cambiare client ID
        }
        throw new IOException(lastError);
    }

    /** Rinnova l'access token se scaduto. Se il refresh token è rifiutato serve un nuovo login. */
    @Override
    public void ensureSession() throws IOException {
        if (!store.isGarminTokenExpired()) return;

        SecretStore.Secrets s = store.snapshot();
        if (s.garminRefreshToken == null || s.garminRefreshToken.isBlank()) {
            store.clearGarmin();
            throw new SessionExpiredException("Sessione Garmin scaduta: rifai il login Garmin");
        }
        String clientId = s.garminClientId != null ? s.garminClientId : GarminConstants.DI_CLIENT_IDS.get(0);

        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", clientId);
        form.put("refresh_token", s.garminRefreshToken);
        form.put("grant_type", "refresh_token");

        HttpResponse<String> resp = postToken(clientId, form);
        int code = resp.statusCode();
        if (code / 100 == 2) {
            if (!saveTokens(resp.body(), clientId, s.garminRefreshToken)) {
                throw new IOException("Refresh Garmin fallito: token vuoto");
            }
        } else if (code >= 400 && code <= 403) {
            store.clearGarmin();
            throw new SessionExpiredException("Sessione Garmin scaduta (" + code + "): rifai il login Garmin");
        } else {
            throw new IOException("Refresh Garmin fallito (" + code + "), riprovo più tardi");
        }
    }

    // ── Upload ───────────────────────────────────────────────────────────────

    /** @return ID attività Garmin, o "sconosciuto" */
    @Override
    public String upload(byte[] fit, String fileName) throws IOException {
        ensureSession();
        String token = store.snapshot().garminAccessToken;
        if (token == null) throw new SessionExpiredException("Non autenticato su Garmin");

        Http.Multipart mp = Http.Multipart.singleFile("file", fileName, fit);
        HttpRequest req = garminHeaders(HttpRequest.newBuilder(URI.create(uploadUrl)))
                .timeout(Http.REQUEST_TIMEOUT)
                .header("Authorization", token)
                .header("NK", "NT")
                .header("Content-Type", mp.contentType())
                .POST(HttpRequest.BodyPublishers.ofByteArray(mp.body()))
                .build();
        HttpResponse<String> resp = Http.send(req, HttpResponse.BodyHandlers.ofString());
        int code = resp.statusCode();

        if (code / 100 == 2) return parseActivityId(resp.body());
        if (code == 409) throw new DuplicateActivityException();
        if (code == 401) {
            store.clearGarmin();
            throw new SessionExpiredException("Sessione Garmin scaduta: rifai il login Garmin");
        }
        throw new IOException("Upload fallito (" + code + "): " + Http.snippet(resp.body()));
    }

    public void logout() {
        store.clearGarmin();
    }

    @Override
    public boolean isLoggedIn() {
        return store.isGarminLoggedIn();
    }

    // ── Helper ───────────────────────────────────────────────────────────────

    private HttpResponse<String> postToken(String clientId, Map<String, String> form) throws IOException {
        HttpRequest req = garminHeaders(HttpRequest.newBuilder(URI.create(tokenUrl)))
                .timeout(Http.REQUEST_TIMEOUT)
                .header("Authorization", basicAuth(clientId))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Http.formEncode(form)))
                .build();
        return Http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    /** Header che identificano l'app Android Garmin, richiesti dalle API DI/upload. */
    private static HttpRequest.Builder garminHeaders(HttpRequest.Builder b) {
        return b.header("User-Agent", GarminConstants.USER_AGENT)
                .header("x-garmin-user-agent", GarminConstants.X_USER_AGENT)
                .header("x-garmin-paired-app-version", "10861")
                .header("x-garmin-client-platform", "Android")
                .header("x-app-ver", "10861")
                .header("x-lang", "en")
                .header("x-gcexperience", "GC5");
    }

    private boolean saveTokens(String body, String clientId, String fallbackRefresh) {
        DiTokenResponse t;
        try {
            t = Json.GSON.fromJson(body, DiTokenResponse.class);
        } catch (RuntimeException e) {
            return false;
        }
        if (t == null || t.accessToken() == null || t.accessToken().isBlank()) return false;
        store.update(s -> {
            s.garminAccessToken = "Bearer " + t.accessToken();
            s.garminRefreshToken = t.refreshToken() != null ? t.refreshToken() : fallbackRefresh;
            s.garminClientId = clientId;
            // 60 s di margine; senza expires_in il token viene considerato scaduto e si rinnova al primo uso
            s.garminTokenExpiry = t.expiresIn() != null
                    ? System.currentTimeMillis() + (t.expiresIn() - 60) * 1000
                    : 0L;
        });
        return true;
    }

    /** Basic base64("<clientId>:") con password vuota, come richiesto da diauth.garmin.com. */
    static String basicAuth(String clientId) {
        return "Basic " + Base64.getEncoder().encodeToString((clientId + ":").getBytes(StandardCharsets.UTF_8));
    }

    static String parseActivityId(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonObject result = root.getAsJsonObject("detailedImportResult");
            JsonArray ok = result != null ? result.getAsJsonArray("successes") : null;
            if (ok != null && !ok.isEmpty()) {
                JsonElement id = ok.get(0).getAsJsonObject().get("internalId");
                if (id != null && !id.isJsonNull()) return id.getAsString();
            }
        } catch (RuntimeException ignored) {
            // risposta inattesa: l'upload è comunque andato (2xx)
        }
        return "sconosciuto";
    }
}
