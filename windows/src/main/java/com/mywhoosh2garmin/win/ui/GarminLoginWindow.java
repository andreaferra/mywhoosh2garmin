package com.mywhoosh2garmin.win.ui;

import com.mywhoosh2garmin.win.core.AppLog;
import com.mywhoosh2garmin.win.garmin.GarminConstants;
import com.mywhoosh2garmin.win.garmin.ServiceTickets;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Scene;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.layout.StackPane;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import netscape.javascript.JSObject;

import java.net.CookieHandler;
import java.net.CookieManager;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Login Garmin in una WebView JavaFX (stesso meccanismo della versione Android).
 *
 * Il service ticket è il campo JSON `serviceTicketId` nella RISPOSTA della POST
 * `/mobile/api/login` (o `/mobile/api/mfa/verifyCode`) fatta dalla pagina di login: si inietta uno
 * script che intercetta fetch/XHR e lo passa a Java. Ripiego: un eventuale redirect verso SERVICE_URL.
 */
public final class GarminLoginWindow {

    /** Intercetta le risposte JSON di login e passa serviceTicketId al ponte Java. */
    private static final String HOOK_JS = """
            (function () {
              if (window.__mw2gHooked) return;
              window.__mw2gHooked = true;
              function inspect(url, text) {
                try {
                  if (!url) return;
                  var u = String(url);
                  if (u.indexOf('/mobile/api/login') === -1 && u.indexOf('/mobile/api/mfa/verifyCode') === -1) return;
                  var j = JSON.parse(text);
                  if (j && j.serviceTicketId) { MW2G.onServiceTicket(String(j.serviceTicketId)); }
                } catch (e) {}
              }
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function () {
                  var args = arguments;
                  var u = (args[0] && args[0].url) ? args[0].url : String(args[0]);
                  return origFetch.apply(this, args).then(function (resp) {
                    try { resp.clone().text().then(function (t) { inspect(u, t); }); } catch (e) {}
                    return resp;
                  });
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              XMLHttpRequest.prototype.open = function (method, url) {
                this.__mw2gUrl = url;
                return origOpen.apply(this, arguments);
              };
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.send = function () {
                var xhr = this;
                xhr.addEventListener('load', function () {
                  try { inspect(xhr.__mw2gUrl, xhr.responseText); } catch (e) {}
                });
                return origSend.apply(this, arguments);
              };
            })();
            """;

    private final Stage stage;
    private final WebEngine engine;
    private final Consumer<String> onTicket;
    private final Consumer<String> onFailure;
    // Riferimento forte: WebView tiene il ponte solo con un riferimento debole
    private final TicketBridge bridge = new TicketBridge();
    private boolean finished;

    /** Chiamato dal JavaScript della pagina (deve essere public). */
    public final class TicketBridge {
        public void onServiceTicket(String ticket) {
            Platform.runLater(() -> finishWithTicket(ticket));
        }
    }

    /**
     * @param onTicket  ticket valido (thread JavaFX): va scambiato SUBITO, scade in pochi secondi
     * @param onFailure messaggio d'errore, o null se l'utente ha chiuso la finestra
     */
    public GarminLoginWindow(Window owner, Consumer<String> onTicket, Consumer<String> onFailure) {
        this.onTicket = onTicket;
        this.onFailure = onFailure;

        // Sessione pulita: evita di restare loggati con un account Garmin precedente
        CookieHandler.setDefault(new CookieManager());

        WebView webView = new WebView();
        engine = webView.getEngine();
        engine.setJavaScriptEnabled(true);
        engine.setUserAgent(GarminConstants.WEBVIEW_USER_AGENT);

        ProgressIndicator progress = new ProgressIndicator();
        progress.setMaxSize(48, 48);
        progress.visibleProperty().bind(engine.getLoadWorker().runningProperty());

        engine.getLoadWorker().stateProperty().addListener((obs, old, state) -> {
            if (state == Worker.State.SUCCEEDED) injectHook();
        });
        engine.locationProperty().addListener((obs, old, url) -> onLocation(url));

        stage = new Stage();
        stage.initOwner(owner);
        stage.initModality(Modality.WINDOW_MODAL);
        stage.setTitle("Accedi a Garmin Connect");
        stage.setScene(new Scene(new StackPane(webView, progress), 480, 720));
        stage.setOnHidden(e -> {
            if (!finished) {
                finished = true;
                onFailure.accept(null);
            }
        });
    }

    public void show() {
        stage.show();
        engine.load(GarminConstants.LOGIN_URL);
    }

    private void injectHook() {
        String url = engine.getLocation();
        // Lo script e il ponte vanno esposti solo alle pagine garmin.com
        if (!ServiceTickets.isGarminHost(url)) return;
        try {
            JSObject window = (JSObject) engine.executeScript("window");
            window.setMember("MW2G", bridge);
            engine.executeScript(HOOK_JS);
        } catch (RuntimeException e) {
            AppLog.warn("Login Garmin: impossibile preparare la pagina (" + e.getMessage() + ")");
        }
    }

    private void onLocation(String url) {
        if (url == null || url.isBlank() || url.startsWith("about:")) return;
        if (ServiceTickets.isRedirectToService(url)) {
            Optional<String> ticket = ServiceTickets.fromRedirectUrl(url);
            if (ticket.isPresent()) finishWithTicket(ticket.get());
            else fail("Redirect Garmin senza service ticket");
            return;
        }
        if (!ServiceTickets.isGarminHost(url)) {
            // Naviga solo dentro garmin.com
            AppLog.warn("Login Garmin: navigazione bloccata fuori da garmin.com");
            Platform.runLater(() -> engine.getLoadWorker().cancel());
        }
    }

    private void finishWithTicket(String ticket) {
        if (finished) return;
        if (!ServiceTickets.isValid(ticket)) {
            fail("Service ticket in formato inatteso");
            return;
        }
        finished = true;
        stage.close();
        onTicket.accept(ticket);
    }

    private void fail(String message) {
        if (finished) return;
        finished = true;
        stage.close();
        onFailure.accept(message);
    }
}
