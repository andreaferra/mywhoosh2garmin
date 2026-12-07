package com.mywhoosh2garmin.win.ui;

import com.mywhoosh2garmin.win.core.AppLog;
import com.mywhoosh2garmin.win.core.AppPaths;
import com.mywhoosh2garmin.win.garmin.GarminConstants;
import com.mywhoosh2garmin.win.garmin.LoginHookScript;
import com.mywhoosh2garmin.win.garmin.ServiceTickets;
import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.browser.CefMessageRouter;
import org.cef.callback.CefQueryCallback;
import org.cef.handler.CefLoadHandlerAdapter;
import org.cef.handler.CefMessageRouterHandlerAdapter;
import org.cef.handler.CefRequestHandlerAdapter;
import org.cef.network.CefCookieManager;
import org.cef.network.CefRequest;

import javax.swing.BorderFactory;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Login Garmin in un Chromium integrato (JCEF), compatibile con la pagina di login Garmin e Cloudflare.
 *
 * Al primo utilizzo scarica Chromium (~100 MB) in %APPDATA%\MyWhoosh2Garmin\jcef-bundle.
 * Il ticket arriva come in Android: uno script iniettato intercetta la risposta JSON di
 * /mobile/api/login e lo passa a Java (qui con window.cefQuery). Ripiego: redirect verso SERVICE_URL.
 *
 * La finestra è Swing (JCEF usa AWT). Le callback vengono chiamate sul thread Swing:
 * chi le riceve deve passare al thread JavaFX se tocca la UI.
 */
public final class GarminCefLogin {

    private static final Object LOCK = new Object();
    private static CefApp cefApp; // uno solo per processo

    private final Consumer<String> onTicket;
    private final Consumer<String> onFailure;
    private final AtomicBoolean finished = new AtomicBoolean();
    private final JFrame frame = new JFrame("Accedi a Garmin Connect");
    private final JLabel status = new JLabel("<html>Preparazione del browser…<br>"
            + "La prima volta scarica Chromium (~100 MB): può volerci qualche minuto.</html>");
    private final JProgressBar bar = new JProgressBar(0, 100);
    private CefClient client;
    private CefBrowser browser;

    private GarminCefLogin(Consumer<String> onTicket, Consumer<String> onFailure) {
        this.onTicket = onTicket;
        this.onFailure = onFailure;
    }

    /**
     * Apre la finestra di login.
     *
     * @param onTicket      ticket valido: va scambiato SUBITO, scade in pochi secondi
     * @param onFailure     messaggio d'errore, o null se l'utente ha chiuso la finestra
     * @param onUnavailable Chromium non avviabile: il chiamante usa il ripiego (WebView JavaFX)
     */
    public static void open(Consumer<String> onTicket, Consumer<String> onFailure, Runnable onUnavailable) {
        GarminCefLogin login = new GarminCefLogin(onTicket, onFailure);
        SwingUtilities.invokeLater(() -> login.start(onUnavailable));
    }

    /** Da chiamare all'uscita dall'app: chiude i processi di Chromium. */
    public static void shutdown() {
        synchronized (LOCK) {
            if (cefApp != null) {
                try {
                    cefApp.dispose();
                } catch (RuntimeException ignored) {
                    // in uscita non importa
                }
                cefApp = null;
            }
        }
    }

    // ── Avvio ────────────────────────────────────────────────────────────────

    private void start(Runnable onUnavailable) {
        JPanel loading = new JPanel(new BorderLayout(0, 8));
        loading.setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));
        bar.setIndeterminate(true);
        loading.add(status, BorderLayout.NORTH);
        loading.add(bar, BorderLayout.CENTER);

        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (finished.compareAndSet(false, true)) onFailure.accept(null); // annullato dall'utente
                dispose();
            }
        });
        frame.getContentPane().add(loading, BorderLayout.NORTH);
        frame.setSize(500, 780);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        Thread init = new Thread(() -> {
            CefApp app;
            try {
                app = ensureCefApp();
            } catch (Exception | LinkageError e) {
                AppLog.warn("Browser Chromium non disponibile (" + e + "): uso il browser JavaFX");
                SwingUtilities.invokeLater(() -> {
                    finished.set(true); // la finestra è sostituita dal ripiego, non è un annullamento
                    frame.dispose();
                    onUnavailable.run();
                });
                return;
            }
            SwingUtilities.invokeLater(() -> showBrowser(app));
        }, "cef-init");
        init.setDaemon(true);
        init.start();
    }

    private CefApp ensureCefApp() throws Exception {
        synchronized (LOCK) {
            if (cefApp != null) return cefApp;
            CefAppBuilder builder = new CefAppBuilder();
            builder.setInstallDir(AppPaths.home().resolve("jcef-bundle").toFile());
            builder.getCefSettings().windowless_rendering_enabled = false;
            // Niente cache su disco: ogni login parte da una sessione pulita
            builder.getCefSettings().cache_path = null;
            builder.setAppHandler(new MavenCefAppHandlerAdapter() {});
            cefApp = builder.build();
            AppLog.info("Browser Chromium pronto");
            return cefApp;
        }
    }

    // ── Browser ──────────────────────────────────────────────────────────────

    private void showBrowser(CefApp app) {
        if (finished.get()) return; // chiusa durante il download

        // Sessione pulita: evita di restare loggati con un account Garmin precedente
        CefCookieManager cookies = CefCookieManager.getGlobalManager();
        if (cookies != null) cookies.deleteCookies("", "");

        client = app.createClient();

        CefMessageRouter router = CefMessageRouter.create();
        router.addHandler(new CefMessageRouterHandlerAdapter() {
            @Override
            public boolean onQuery(CefBrowser b, CefFrame f, long queryId, String request,
                                   boolean persistent, CefQueryCallback callback) {
                if (request == null || !request.startsWith(LoginHookScript.CEF_PREFIX)) return false;
                // Accetta il ticket solo da pagine garmin.com
                if (f == null || !ServiceTickets.isGarminHost(f.getURL())) {
                    callback.failure(403, "origine non ammessa");
                    return true;
                }
                callback.success("");
                String ticket = request.substring(LoginHookScript.CEF_PREFIX.length());
                SwingUtilities.invokeLater(() -> finishWithTicket(ticket));
                return true;
            }
        }, true);
        client.addMessageRouter(router);

        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadStart(CefBrowser b, CefFrame f, CefRequest.TransitionType transitionType) {
                inject(b, f); // il prima possibile, prima degli script della pagina
            }

            @Override
            public void onLoadEnd(CefBrowser b, CefFrame f, int httpStatusCode) {
                inject(b, f); // di nuovo a pagina caricata (lo script è idempotente)
            }
        });

        client.addRequestHandler(new CefRequestHandlerAdapter() {
            @Override
            public boolean onBeforeBrowse(CefBrowser b, CefFrame f, CefRequest request,
                                          boolean userGesture, boolean isRedirect) {
                String url = request.getURL();
                if (ServiceTickets.isRedirectToService(url)) {
                    Optional<String> ticket = ServiceTickets.fromRedirectUrl(url);
                    SwingUtilities.invokeLater(() -> {
                        if (ticket.isPresent()) finishWithTicket(ticket.get());
                        else fail("Redirect Garmin senza service ticket");
                    });
                    return true; // non serve caricare la pagina di destinazione
                }
                if (f != null && f.isMain() && !ServiceTickets.isGarminHost(url)) {
                    AppLog.warn("Login Garmin: navigazione bloccata fuori da garmin.com");
                    return true; // la finestra principale resta su garmin.com (i frame interni, es. captcha, no)
                }
                return false;
            }
        });

        browser = client.createBrowser(GarminConstants.LOGIN_URL, false, false);
        frame.getContentPane().removeAll();
        frame.getContentPane().add(browser.getUIComponent(), BorderLayout.CENTER);
        frame.revalidate();
        frame.repaint();
    }

    private static void inject(CefBrowser b, CefFrame f) {
        if (f == null || !f.isMain()) return;
        String url = f.getURL();
        if (!ServiceTickets.isGarminHost(url)) return; // script e ponte solo su garmin.com
        b.executeJavaScript(LoginHookScript.forCef(), url, 0);
    }

    // ── Fine ─────────────────────────────────────────────────────────────────

    private void finishWithTicket(String ticket) {
        if (!ServiceTickets.isValid(ticket)) {
            fail("Service ticket in formato inatteso");
            return;
        }
        if (!finished.compareAndSet(false, true)) return;
        dispose();
        onTicket.accept(ticket);
    }

    private void fail(String message) {
        if (!finished.compareAndSet(false, true)) return;
        dispose();
        onFailure.accept(message);
    }

    private void dispose() {
        frame.setVisible(false);
        if (browser != null) {
            browser.close(true);
            browser = null;
        }
        if (client != null) {
            client.dispose();
            client = null;
        }
        frame.dispose();
    }
}
