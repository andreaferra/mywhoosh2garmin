package com.mywhoosh2garmin.win.garmin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mywhoosh2garmin.win.core.DataProtector;
import com.mywhoosh2garmin.win.core.SecretStore;
import com.mywhoosh2garmin.win.core.Settings;
import com.mywhoosh2garmin.win.mywhoosh.MyWhooshActivity;
import com.mywhoosh2garmin.win.mywhoosh.MyWhooshClient;
import com.mywhoosh2garmin.win.sync.SyncService;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Test del core senza rete: un server HTTP locale finge MyWhoosh e Garmin e controlla
 * le richieste (header, form, multipart, contenuto del FIT caricato).
 *
 * Uso: java -cp <classi>:gson.jar com.mywhoosh2garmin.win.garmin.CoreTest
 */
public class CoreTest {

    static int pass = 0, fail = 0;

    static void check(boolean cond, String msg) {
        System.out.println((cond ? "   OK   " : "   FAIL ") + msg);
        if (cond) pass++; else fail++;
    }

    // ── Stato del server finto ───────────────────────────────────────────────
    static final List<String[]> rides = new ArrayList<>(); // {id, startTime}
    static final List<String> uploadedFiles = new ArrayList<>();
    static final Set<String> onGarmin = new HashSet<>();
    static final List<String> tokenGrants = new ArrayList<>();
    static volatile String refreshMode = "ok";   // ok | reject
    static volatile int uploadForceStatus = 0;    // 0 = normale
    static volatile boolean headersOk = true;
    static volatile boolean spoofSeen = false;
    static volatile int fitManufacturerUploaded = -1;

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/users/login", CoreTest::mwLogin);
        server.createContext("/ridelogs", CoreTest::mwRides);
        server.createContext("/fit/", CoreTest::mwFit);
        server.createContext("/token", CoreTest::garminToken);
        server.createContext("/upload", CoreTest::garminUpload);
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/";

        Path tmp = Files.createTempDirectory("mw2g-test");
        SecretStore store = new SecretStore(tmp.resolve("secrets.bin"), new DataProtector.Plain());
        Settings settings = Settings.load(tmp.resolve("settings.json"));
        MyWhooshClient mw = new MyWhooshClient(store, base);
        GarminClient gc = new GarminClient(store, base + "token", base + "upload");
        SyncService sync = new SyncService(mw, gc, settings);

        System.out.println("== ServiceTickets");
        check(ServiceTickets.isValid("ST-0123456789-abc.def_x"), "ticket valido riconosciuto");
        check(!ServiceTickets.isValid("ST-123"), "ticket troppo corto rifiutato");
        check(!ServiceTickets.isValid("XX-0123456789"), "prefisso errato rifiutato");
        check(ServiceTickets.fromRedirectUrl(GarminConstants.SERVICE_URL + "?ticket=ST-abcdefghij123").orElse("").equals("ST-abcdefghij123"),
                "ticket estratto da ?ticket=");
        check(ServiceTickets.fromRedirectUrl(GarminConstants.SERVICE_URL + "?a=1&serviceTicketId=ST-zzzzzzzzzz99").orElse("").equals("ST-zzzzzzzzzz99"),
                "ticket estratto da serviceTicketId");
        check(ServiceTickets.fromRedirectUrl(GarminConstants.SERVICE_URL + "/x").isEmpty(), "nessun ticket → vuoto");
        check(ServiceTickets.isGarminHost("https://sso.garmin.com/x"), "sso.garmin.com è Garmin");
        check(!ServiceTickets.isGarminHost("https://garmin.com.evil.net/x"), "garmin.com.evil.net NON è Garmin");
        check(!ServiceTickets.isGarminHost("http://sso.garmin.com/x"), "http (non https) rifiutato");
        check(GarminClient.basicAuth("ABC").equals("Basic " + Base64.getEncoder().encodeToString("ABC:".getBytes())),
                "Basic auth con password vuota");

        System.out.println("== activitiesToSync");
        List<MyWhooshActivity> w = List.of(act("c", 3), act("b", 2), act("a", 1));
        check(ids(SyncService.activitiesToSync(w, null)).equals(List.of("c")), "senza puntatore: solo l'ultima");
        check(SyncService.activitiesToSync(w, "c").isEmpty(), "puntatore = più recente: nulla");
        check(ids(SyncService.activitiesToSync(w, "a")).equals(List.of("c", "b")), "puntatore in fondo: quelle sopra");
        check(ids(SyncService.activitiesToSync(w, "zz")).equals(List.of("c", "b", "a")), "puntatore sparito: tutta la finestra");
        check(SyncService.activitiesToSync(List.of(), null).isEmpty(), "lista vuota");

        System.out.println("== Sync senza login");
        SyncService.Report r = sync.syncNew();
        check(r.skippedReason() != null && r.synced() == 0, "salta se non collegato: " + r.summary());

        System.out.println("== Login MyWhoosh");
        try {
            mw.login("andrea@example.com", "sbagliata");
            check(false, "password errata deve fallire");
        } catch (IOException e) {
            check(e.getMessage().contains("Credenziali errate"), "errore del server mostrato: " + e.getMessage());
        }
        check(!store.isMyWhooshLoggedIn(), "nessun token dopo login fallito");
        mw.login("andrea@example.com", "giusta");
        check(store.isMyWhooshLoggedIn() && store.snapshot().myWhooshToken.equals("Bearer T1"), "token MyWhoosh salvato con Bearer");

        System.out.println("== Lista attività");
        rides.add(new String[]{"100", "1000"});
        rides.add(new String[]{"300", "3000"});
        rides.add(new String[]{"200", "2000"});
        List<MyWhooshActivity> list = mw.recentActivities(10);
        check(ids(list).equals(List.of("300", "200", "100")), "ordinate per data, ID numerici letti come stringa: " + ids(list));

        System.out.println("== Login Garmin (scambio service ticket)");
        gc.exchangeServiceTicket("ST-0123456789abcdef");
        SecretStore.Secrets s = store.snapshot();
        check(s.garminAccessToken.equals("Bearer A1") && s.garminRefreshToken.equals("R1"), "token DI salvati");
        check("GARMIN_CONNECT_MOBILE_ANDROID_DI_2024Q4".equals(s.garminClientId), "client ID rifiutato → usato il successivo");
        check(s.garminTokenExpiry > System.currentTimeMillis(), "scadenza impostata");
        check(tokenGrants.size() == 2, "due tentativi di scambio (primo client ID rifiutato)");
        check(headersOk, "header Garmin (UA, x-garmin-*, Basic) presenti");

        System.out.println("== Sync automatica");
        r = sync.syncNew();
        check(r.synced() == 1 && !r.hasError(), "prima volta: solo l'ultima → " + r.summary());
        check(uploadedFiles.equals(List.of("mywhoosh_300.fit")), "caricata la 300: " + uploadedFiles);
        check("300".equals(settings.getLastSyncedActivityId()), "puntatore sulla 300");
        check(spoofSeen && fitManufacturerUploaded == 1, "il FIT caricato risulta Garmin (manufacturer=1)");
        check(Settings.load(tmp.resolve("settings.json")).getLastSyncedActivityId().equals("300"), "puntatore salvato su disco");

        r = sync.syncNew();
        check(r.synced() == 0 && !r.hasError() && uploadedFiles.size() == 1, "nessuna novità: " + r.summary());

        rides.add(new String[]{"500", "5000"});
        rides.add(new String[]{"400", "4000"});
        r = sync.syncNew();
        check(r.synced() == 2, "due nuove: " + r.summary());
        check(uploadedFiles.subList(1, 3).equals(List.of("mywhoosh_400.fit", "mywhoosh_500.fit")),
                "caricate dalla più vecchia: " + uploadedFiles);
        check("500".equals(settings.getLastSyncedActivityId()), "puntatore sulla 500");

        System.out.println("== Sync manuale e duplicati");
        r = sync.syncLatest();
        check(r.synced() == 0 && r.alreadyPresent() == 1 && !r.hasError(), "409 → già presente, non errore: " + r.summary());

        settings.setSpoofGarminDevice(false);
        rides.add(new String[]{"600", "6000"});
        r = sync.syncLatest();
        check(r.synced() == 1 && fitManufacturerUploaded == 255, "spoof disattivato: FIT caricato con manufacturer originale");
        check("500".equals(settings.getLastSyncedActivityId()), "la sync manuale non sposta il puntatore");
        settings.setSpoofGarminDevice(true);

        System.out.println("== Errore a metà: non si saltano attività");
        rides.add(new String[]{"700", "7000"});
        rides.add(new String[]{"800", "8000"});
        uploadForceStatus = 500;
        r = sync.syncNew();
        check(r.hasError() && r.synced() == 0, "errore server segnalato: " + r.summary());
        check("500".equals(settings.getLastSyncedActivityId()), "puntatore fermo");
        uploadForceStatus = 0;
        r = sync.syncNew();
        // 600 era già stata caricata a mano → 409, poi 700 e 800
        check(r.synced() == 2 && r.alreadyPresent() == 1, "ripartito da lì: " + r.summary());
        check("800".equals(settings.getLastSyncedActivityId()), "puntatore sulla 800");

        System.out.println("== Token scaduto e refresh");
        store.update(x -> x.garminTokenExpiry = 1L);
        rides.add(new String[]{"900", "9000"});
        r = sync.syncNew();
        check(r.synced() == 1 && store.snapshot().garminAccessToken.equals("Bearer A2"), "token rinnovato e upload ok");
        check(store.snapshot().garminRefreshToken.equals("R1"), "refresh token mantenuto se Garmin non ne manda uno nuovo");

        store.update(x -> x.garminTokenExpiry = 1L);
        refreshMode = "reject";
        r = sync.syncNew();
        check(r.garminLoginRequired(), "refresh rifiutato → serve login: " + r.summary());
        check(!store.isGarminLoggedIn(), "token Garmin cancellati");
        check(store.isMyWhooshLoggedIn(), "MyWhoosh resta collegato");

        System.out.println("== Upload 401");
        refreshMode = "ok";
        gc.exchangeServiceTicket("ST-0123456789abcdef");
        uploadForceStatus = 401;
        rides.add(new String[]{"950", "9500"});
        r = sync.syncNew();
        check(r.garminLoginRequired() && !store.isGarminLoggedIn(), "401 in upload → login richiesto");
        uploadForceStatus = 0;

        System.out.println("== Persistenza token");
        SecretStore reopened = new SecretStore(tmp.resolve("secrets.bin"), new DataProtector.Plain());
        check(reopened.isMyWhooshLoggedIn() && !reopened.isGarminLoggedIn(), "stato token riletto dal file");

        server.stop(0);
        System.out.println();
        System.out.println(pass + "/" + (pass + fail) + " controlli passati");
        System.exit(fail == 0 ? 0 : 1);
    }

    // ── Handler MyWhoosh ─────────────────────────────────────────────────────

    static void mwLogin(HttpExchange ex) throws IOException {
        JsonObject req = JsonParser.parseString(body(ex)).getAsJsonObject();
        boolean ok = req.get("UserName").getAsString().equals("andrea@example.com")
                && req.get("Password").getAsString().equals("giusta")
                && req.get("DeviceType").getAsInt() == 2;
        respond(ex, 200, ok ? "{\"WhooshId\":\"W1\",\"Token\":\"T1\"}" : "{\"ErrorMessage\":\"Credenziali errate\"}");
    }

    static void mwRides(HttpExchange ex) throws IOException {
        Map<String, String> q = query(ex.getRequestURI().getRawQuery());
        if (!"Bearer T1".equals(ex.getRequestHeaders().getFirst("Authorization")) || !"W1".equals(q.get("whooshId"))) {
            respond(ex, 401, "");
            return;
        }
        String base = "http://" + ex.getRequestHeaders().getFirst("Host") + "/fit/";
        StringBuilder sb = new StringBuilder("{\"RideLogs\":[");
        for (int i = 0; i < rides.size(); i++) {
            String[] r = rides.get(i);
            if (i > 0) sb.append(',');
            // Id numerico: Gson deve leggerlo come stringa
            sb.append("{\"Id\":").append(r[0]).append(",\"RideName\":\"Ride ").append(r[0])
              .append("\",\"StartTime\":").append(r[1]).append(",\"Duration\":3600,\"Distance\":30000.5")
              .append(",\"FitFileUrl\":\"").append(base).append(r[0]).append("\"}");
        }
        respond(ex, 200, sb.append("]}").toString());
    }

    static void mwFit(HttpExchange ex) throws IOException {
        if (!"Bearer T1".equals(ex.getRequestHeaders().getFirst("Authorization"))) {
            respond(ex, 401, "");
            return;
        }
        byte[] fit = minimalFit();
        ex.sendResponseHeaders(200, fit.length);
        ex.getResponseBody().write(fit);
        ex.close();
    }

    // ── Handler Garmin ───────────────────────────────────────────────────────

    static void garminToken(HttpExchange ex) throws IOException {
        Map<String, String> f = query(body(ex));
        String clientId = f.get("client_id");
        checkGarminHeaders(ex);
        String expectedBasic = "Basic " + Base64.getEncoder().encodeToString((clientId + ":").getBytes());
        if (!expectedBasic.equals(ex.getRequestHeaders().getFirst("Authorization"))) headersOk = false;
        if (!"application/x-www-form-urlencoded".equals(ex.getRequestHeaders().getFirst("Content-Type"))) headersOk = false;

        if (GarminConstants.DI_GRANT_TYPE_SERVICE_TICKET.equals(f.get("grant_type"))) {
            tokenGrants.add(clientId);
            if (!GarminConstants.SERVICE_URL.equals(f.get("service_url")) || !f.get("service_ticket").startsWith("ST-")) {
                respond(ex, 400, "{\"error\":\"bad request\"}");
            } else if (clientId.endsWith("2025Q2")) {
                respond(ex, 400, "{\"error\":\"invalid_client\"}");
            } else {
                respond(ex, 200, "{\"access_token\":\"A1\",\"refresh_token\":\"R1\",\"expires_in\":3600,\"token_type\":\"Bearer\"}");
            }
        } else if ("refresh_token".equals(f.get("grant_type"))) {
            if ("reject".equals(refreshMode) || !"R1".equals(f.get("refresh_token"))) {
                respond(ex, 401, "{\"error\":\"invalid_grant\"}");
            } else {
                respond(ex, 200, "{\"access_token\":\"A2\",\"expires_in\":3600}");
            }
        } else {
            respond(ex, 400, "");
        }
    }

    static void garminUpload(HttpExchange ex) throws IOException {
        checkGarminHeaders(ex);
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (!"NT".equals(ex.getRequestHeaders().getFirst("NK"))) headersOk = false;
        if (uploadForceStatus != 0) {
            respond(ex, uploadForceStatus, "{\"error\":\"forced\"}");
            return;
        }
        if (auth == null || !auth.startsWith("Bearer A")) {
            respond(ex, 401, "");
            return;
        }
        String ct = ex.getRequestHeaders().getFirst("Content-Type");
        byte[] raw = ex.getRequestBody().readAllBytes();
        String boundary = ct.substring(ct.indexOf("boundary=") + 9);
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        int nameAt = text.indexOf("filename=\"") + 10;
        String fileName = text.substring(nameAt, text.indexOf('"', nameAt));
        int start = text.indexOf("\r\n\r\n") + 4;
        int end = text.indexOf("\r\n--" + boundary + "--");
        byte[] fit = java.util.Arrays.copyOfRange(raw, start, end);
        // file_id data message: header 14, definizione 0x40.. (5+3*3=15 byte) poi 1 byte header + type(1) + manufacturer(2)
        int manuf = (fit[14 + 15 + 2] & 0xFF) | (fit[14 + 15 + 3] & 0xFF) << 8;
        fitManufacturerUploaded = manuf;
        if (manuf == 1) spoofSeen = true;

        if (!onGarmin.add(fileName)) {
            respond(ex, 409, "{\"detailedImportResult\":{\"failures\":[{\"messages\":[{\"content\":\"Duplicate Activity.\"}]}]}}");
            return;
        }
        uploadedFiles.add(fileName);
        respond(ex, 201, "{\"detailedImportResult\":{\"uploadId\":1,\"successes\":[{\"internalId\":" + (10000 + uploadedFiles.size()) + "}],\"failures\":[]}}");
    }

    static void checkGarminHeaders(HttpExchange ex) {
        var h = ex.getRequestHeaders();
        if (!GarminConstants.USER_AGENT.equals(h.getFirst("User-Agent"))
                || !GarminConstants.X_USER_AGENT.equals(h.getFirst("x-garmin-user-agent"))
                || !"Android".equals(h.getFirst("x-garmin-client-platform"))) {
            headersOk = false;
        }
    }

    // ── Helper ───────────────────────────────────────────────────────────────

    static MyWhooshActivity act(String id, long t) {
        return new MyWhooshActivity(id, id, t, 0, 0, null, null, null);
    }

    static List<String> ids(List<MyWhooshActivity> l) {
        return l.stream().map(MyWhooshActivity::id).toList();
    }

    static String body(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    static Map<String, String> query(String q) {
        Map<String, String> m = new HashMap<>();
        if (q == null) return m;
        for (String p : q.split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0) m.put(URLDecoder.decode(p.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(p.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    static void respond(HttpExchange ex, int code, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
        if (b.length > 0) ex.getResponseBody().write(b);
        ex.close();
    }

    /** FIT minimo: file_id (manufacturer 255) + 3 record + session senza medie. */
    static byte[] minimalFit() {
        java.io.ByteArrayOutputStream d = new java.io.ByteArrayOutputStream();
        // definizione file_id: local 0, little endian, global 0, 3 campi: type(0,1,enum) manufacturer(1,2,u16) product(2,2,u16)
        d.writeBytes(new byte[]{0x40, 0, 0, 0, 0, 3, 0, 1, 0, 1, 2, (byte) 0x84, 2, 2, (byte) 0x84});
        d.writeBytes(new byte[]{0x00, 4, (byte) 255, 0, 1, 0});
        // record: local 1, global 20: heart_rate(3,1,u8) power(7,2,u16)
        d.writeBytes(new byte[]{0x41, 0, 0, 20, 0, 2, 3, 1, 2, 7, 2, (byte) 0x84});
        for (int i = 0; i < 3; i++) d.writeBytes(new byte[]{0x01, (byte) (130 + i), (byte) 200, 0});
        // session: local 2, global 18: avg_heart_rate(16,1,u8) avg_power(20,2,u16) — invalid
        d.writeBytes(new byte[]{0x42, 0, 0, 18, 0, 2, 16, 1, 2, 20, 2, (byte) 0x84});
        d.writeBytes(new byte[]{0x02, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
        byte[] data = d.toByteArray();

        byte[] out = new byte[14 + data.length + 2];
        out[0] = 14;
        out[1] = 0x20;
        out[2] = (byte) 0x54;
        out[3] = 0x08;
        out[4] = (byte) data.length;
        out[5] = (byte) (data.length >> 8);
        out[8] = '.'; out[9] = 'F'; out[10] = 'I'; out[11] = 'T';
        System.arraycopy(data, 0, out, 14, data.length);
        int crc = crc(out, out.length - 2);
        out[out.length - 2] = (byte) crc;
        out[out.length - 1] = (byte) (crc >> 8);
        return out;
    }

    static int crc(byte[] b, int len) {
        int[] t = {0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
                0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400};
        int c = 0;
        for (int i = 0; i < len; i++) {
            int v = b[i] & 0xFF;
            for (int nib : new int[]{v & 0xF, v >> 4}) c = ((c >> 4) & 0x0FFF) ^ t[c & 0xF] ^ t[nib];
        }
        return c;
    }
}
