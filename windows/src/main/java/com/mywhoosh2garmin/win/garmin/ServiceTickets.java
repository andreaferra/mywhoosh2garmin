package com.mywhoosh2garmin.win.garmin;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Validazione ed estrazione del service ticket Garmin ("ST-..."). Senza dipendenze UI, testabile. */
public final class ServiceTickets {

    private static final Pattern TICKET = Pattern.compile("^ST-[A-Za-z0-9._-]{8,}$");
    private static final Pattern TICKET_IN_URL = Pattern.compile("ST-[A-Za-z0-9._-]{8,}");

    private ServiceTickets() {}

    public static boolean isValid(String ticket) {
        return ticket != null && TICKET.matcher(ticket).matches();
    }

    /** Ticket da un eventuale redirect verso il SERVICE_URL (ripiego: di norma arriva dal JSON di login). */
    public static Optional<String> fromRedirectUrl(String url) {
        if (url == null) return Optional.empty();
        try {
            String query = URI.create(url).getRawQuery();
            if (query != null) {
                for (String part : query.split("&")) {
                    int eq = part.indexOf('=');
                    if (eq <= 0) continue;
                    String key = URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8);
                    if (key.equals("serviceTicketId") || key.equals("ticket")) {
                        String v = URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
                        if (isValid(v)) return Optional.of(v);
                    }
                }
            }
        } catch (IllegalArgumentException ignored) {
            // URL non parsabile: si prova con la regex
        }
        Matcher m = TICKET_IN_URL.matcher(url);
        return m.find() ? Optional.of(m.group()) : Optional.empty();
    }

    public static boolean isRedirectToService(String url) {
        return url != null && url.startsWith(GarminConstants.SERVICE_URL);
    }

    /** true solo per https://garmin.com e sottodomini: lo script di cattura non va esposto ad altri siti. */
    public static boolean isGarminHost(String url) {
        if (url == null) return false;
        try {
            URI u = URI.create(url);
            String host = u.getHost();
            if (host == null || !"https".equalsIgnoreCase(u.getScheme())) return false;
            host = host.toLowerCase();
            return host.equals("garmin.com") || host.endsWith(".garmin.com");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
