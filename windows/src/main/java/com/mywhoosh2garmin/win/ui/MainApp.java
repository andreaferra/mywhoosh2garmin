package com.mywhoosh2garmin.win.ui;

import com.mywhoosh2garmin.win.core.AppLog;
import com.mywhoosh2garmin.win.core.SecretStore;
import com.mywhoosh2garmin.win.core.Settings;
import com.mywhoosh2garmin.win.core.WindowsStartup;
import com.mywhoosh2garmin.win.garmin.GarminClient;
import com.mywhoosh2garmin.win.mywhoosh.MyWhooshClient;
import com.mywhoosh2garmin.win.sync.AutoSyncScheduler;
import com.mywhoosh2garmin.win.sync.SyncService;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Separator;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;
import javafx.util.StringConverter;

import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Finestra principale + icona nell'area di notifica + controllo automatico. */
public class MainApp extends Application {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault());
    private static final String OK_STYLE = "-fx-text-fill: #1b7f3b; -fx-font-weight: bold;";
    private static final String KO_STYLE = "-fx-text-fill: #9a9a9a;";

    private Settings settings;
    private SecretStore store;
    private MyWhooshClient myWhoosh;
    private GarminClient garmin;
    private SyncService sync;
    private AutoSyncScheduler scheduler;
    private TrayManager tray;
    private volatile boolean loginNotified;

    /** Login, scambio ticket e sync manuale: un thread solo, fuori dal thread della UI. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "worker");
        t.setDaemon(true);
        return t;
    });

    private Stage stage;
    private final Label mwStatus = new Label();
    private final Label garminStatus = new Label();
    private final Button mwButton = new Button();
    private final Button garminButton = new Button();
    private final Button syncButton = new Button("Sincronizza ultima attività");
    private final Label syncResult = new Label();
    private final CheckBox autoSyncBox = new CheckBox("Controllo automatico nuove attività");
    private final ComboBox<Integer> intervalBox = new ComboBox<>();
    private final Label nextRunLabel = new Label();
    private final CheckBox spoofBox = new CheckBox("Fai contare le attività nel Training Load Garmin");
    private final CheckBox startupBox = new CheckBox("Avvia con Windows (ridotta a icona)");
    private final ListView<String> logView = new ListView<>();

    @Override
    public void start(Stage primaryStage) {
        this.stage = primaryStage;
        settings = Settings.load();
        store = new SecretStore();
        myWhoosh = new MyWhooshClient(store);
        garmin = new GarminClient(store);
        sync = new SyncService(myWhoosh, garmin, settings);

        AppLog.recent().forEach(e -> logView.getItems().add(e.format()));
        AppLog.addListener(e -> Platform.runLater(() -> {
            logView.getItems().add(e.format());
            if (logView.getItems().size() > 300) logView.getItems().remove(0);
            logView.scrollTo(logView.getItems().size() - 1);
        }));

        tray = new TrayManager(
                () -> Platform.runLater(this::showWindow),
                () -> Platform.runLater(this::syncLatest),
                () -> Platform.runLater(this::exit));
        boolean inTray = tray.install();
        Platform.setImplicitExit(!inTray);

        stage.setTitle("MyWhoosh2Garmin");
        stage.setScene(new Scene(buildUi(), 560, 640));
        stage.setOnCloseRequest(e -> {
            if (tray.isInstalled()) {
                e.consume();
                stage.hide();
                if (!settings.isAutoSync()) {
                    tray.notify("MyWhoosh2Garmin", "L'app resta nell'area di notifica. Esci dal menu dell'icona.", false);
                }
            } else {
                exit();
            }
        });

        scheduler = new AutoSyncScheduler(this::autoSync);
        scheduler.apply(settings.isAutoSync(), settings.getIntervalHours());

        // aggiorna "prossimo controllo" ogni 30 s
        javafx.animation.Timeline tick = new javafx.animation.Timeline(
                new javafx.animation.KeyFrame(Duration.seconds(30), e -> refreshNextRun()));
        tick.setCycleCount(javafx.animation.Animation.INDEFINITE);
        tick.play();

        refreshStatus();
        AppLog.info("App avviata (token cifrati con " + (System.getProperty("os.name", "").toLowerCase().startsWith("windows") ? "DPAPI" : "nessuna cifratura") + ")");

        boolean minimized = getParameters().getRaw().contains("--minimized");
        if (!(minimized && inTray)) stage.show();
    }

    // ── UI ───────────────────────────────────────────────────────────────────

    private VBox buildUi() {
        Label title = new Label("MyWhoosh → Garmin Connect");
        title.setStyle("-fx-font-size: 18px; -fx-font-weight: bold;");

        GridPane accounts = new GridPane();
        accounts.setHgap(12);
        accounts.setVgap(8);
        accounts.addRow(0, new Label("MyWhoosh"), mwStatus, mwButton);
        accounts.addRow(1, new Label("Garmin Connect"), garminStatus, garminButton);
        GridPane.setHgrow(mwStatus, Priority.ALWAYS);
        mwButton.setOnAction(e -> toggleMyWhoosh());
        garminButton.setOnAction(e -> toggleGarmin());
        mwButton.setMinWidth(110);
        garminButton.setMinWidth(110);

        syncButton.setOnAction(e -> syncLatest());
        syncResult.setWrapText(true);

        autoSyncBox.setSelected(settings.isAutoSync());
        autoSyncBox.setOnAction(e -> {
            settings.setAutoSync(autoSyncBox.isSelected());
            applySchedule();
        });
        intervalBox.getItems().addAll(Arrays.stream(Settings.INTERVAL_CHOICES_HOURS).boxed().toList());
        intervalBox.setValue(settings.getIntervalHours());
        intervalBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer h) {
                return h == null ? "" : (h == 1 ? "ogni ora" : "ogni " + h + " ore");
            }

            @Override
            public Integer fromString(String s) {
                return null;
            }
        });
        intervalBox.disableProperty().bind(autoSyncBox.selectedProperty().not());
        intervalBox.setOnAction(e -> {
            if (intervalBox.getValue() != null) {
                settings.setIntervalHours(intervalBox.getValue());
                applySchedule();
            }
        });
        HBox auto = new HBox(10, autoSyncBox, intervalBox);
        auto.setAlignment(Pos.CENTER_LEFT);

        spoofBox.setSelected(settings.isSpoofGarminDevice());
        spoofBox.setOnAction(e -> settings.setSpoofGarminDevice(spoofBox.isSelected()));
        spoofBox.setTooltip(new Tooltip(
                "Dichiara nel file FIT un Garmin Edge come dispositivo: Garmin calcola Training Load,\n"
                        + "Training Effect e Recovery solo per attività registrate da un suo dispositivo.\n"
                        + "Va contro le condizioni d'uso Garmin: uso personale."));

        startupBox.setSelected(settings.isStartWithWindows());
        startupBox.setDisable(!WindowsStartup.isSupported());
        if (startupBox.isDisabled()) {
            startupBox.setTooltip(new Tooltip("Disponibile avviando l'app dal file .jar su Windows"));
        }
        startupBox.setOnAction(e -> toggleStartup());

        Label logTitle = new Label("Registro");
        logTitle.setStyle("-fx-font-weight: bold;");
        VBox.setVgrow(logView, Priority.ALWAYS);

        VBox root = new VBox(12,
                title,
                accounts,
                new Separator(),
                syncButton, syncResult,
                new Separator(),
                auto, nextRunLabel, spoofBox, startupBox,
                new Separator(),
                logTitle, logView);
        root.setPadding(new Insets(16));
        return root;
    }

    private void refreshStatus() {
        boolean mw = store.isMyWhooshLoggedIn();
        boolean gc = store.isGarminLoggedIn();
        mwStatus.setText(mw ? "Collegato" : "Non collegato");
        mwStatus.setStyle(mw ? OK_STYLE : KO_STYLE);
        mwButton.setText(mw ? "Disconnetti" : "Accedi…");
        garminStatus.setText(gc ? "Collegato" : "Non collegato");
        garminStatus.setStyle(gc ? OK_STYLE : KO_STYLE);
        garminButton.setText(gc ? "Disconnetti" : "Accedi…");
        syncButton.setDisable(!(mw && gc));
        if (gc) loginNotified = false;
        refreshNextRun();
    }

    private void refreshNextRun() {
        nextRunLabel.setText(scheduler == null ? "" : scheduler.nextRun()
                .map(t -> "Prossimo controllo: " + TIME.format(t))
                .orElse(settings.isAutoSync() ? "" : "Controllo automatico disattivato"));
    }

    private void applySchedule() {
        scheduler.apply(settings.isAutoSync(), settings.getIntervalHours());
        AppLog.info(settings.isAutoSync()
                ? "Controllo automatico attivo, " + intervalBox.getConverter().toString(settings.getIntervalHours())
                : "Controllo automatico disattivato");
        refreshNextRun();
    }

    private void showWindow() {
        stage.show();
        stage.setIconified(false);
        stage.toFront();
    }

    // ── Azioni ───────────────────────────────────────────────────────────────

    private void toggleMyWhoosh() {
        if (store.isMyWhooshLoggedIn()) {
            myWhoosh.logout();
            AppLog.info("Disconnesso da MyWhoosh");
            refreshStatus();
            return;
        }
        MyWhooshLoginDialog.ask(stage).ifPresent(c -> {
            mwButton.setDisable(true);
            worker.submit(() -> {
                try {
                    myWhoosh.login(c.email(), c.password());
                    AppLog.info("Collegato a MyWhoosh");
                    Platform.runLater(this::refreshStatus);
                } catch (IOException | RuntimeException ex) {
                    AppLog.error("Login MyWhoosh: " + ex.getMessage());
                    Platform.runLater(() -> showError("Login MyWhoosh non riuscito", ex.getMessage()));
                } finally {
                    Platform.runLater(() -> mwButton.setDisable(false));
                }
            });
        });
    }

    private void toggleGarmin() {
        if (store.isGarminLoggedIn()) {
            garmin.logout();
            AppLog.info("Disconnesso da Garmin");
            refreshStatus();
            return;
        }
        garminButton.setDisable(true);

        // Ticket ricevuto: va scambiato subito (scade in pochi secondi). Thread-agnostico.
        java.util.function.Consumer<String> onTicket = ticket -> worker.submit(() -> {
            try {
                garmin.exchangeServiceTicket(ticket);
                AppLog.info("Collegato a Garmin Connect");
                Platform.runLater(this::refreshStatus);
            } catch (IOException | RuntimeException ex) {
                AppLog.error("Login Garmin: " + ex.getMessage());
                Platform.runLater(() -> showError("Login Garmin non riuscito", ex.getMessage()));
            } finally {
                Platform.runLater(() -> garminButton.setDisable(false));
            }
        });
        // Errore o finestra chiusa (null): può arrivare dal thread Swing o JavaFX
        java.util.function.Consumer<String> onFailure = error -> Platform.runLater(() -> {
            garminButton.setDisable(false);
            if (error != null) {
                AppLog.error("Login Garmin: " + error);
                showError("Login Garmin non riuscito", error);
            }
        });

        // Chromium integrato; se non parte, ripiego sulla WebView JavaFX
        GarminCefLogin.open(onTicket, onFailure,
                () -> Platform.runLater(() -> new GarminLoginWindow(stage, onTicket, onFailure).show()));
    }

    private void syncLatest() {
        syncButton.setDisable(true);
        syncResult.setText("Sincronizzazione in corso…");
        boolean windowVisible = stage.isShowing(); // letto sul thread JavaFX
        worker.submit(() -> {
            String summary;
            try {
                SyncService.Report r = sync.syncLatest();
                summary = r.summary();
                AppLog.info("Sync manuale: " + summary);
                if (!windowVisible) notifyReport(r, true); // avviata dal menu dell'icona
            } catch (RuntimeException ex) {
                summary = "Errore inatteso: " + ex;
                AppLog.error(summary);
            }
            String text = summary;
            Platform.runLater(() -> {
                syncResult.setText(text);
                refreshStatus();
            });
        });
    }

    /** Chiamato dal thread del controllo automatico. */
    private void autoSync() {
        SyncService.Report r = sync.syncNew();
        if (r.synced() > 0 || r.hasError() || r.garminLoginRequired()) AppLog.info("Controllo automatico: " + r.summary());
        notifyReport(r, false);
        Platform.runLater(this::refreshStatus);
    }

    private void notifyReport(SyncService.Report r, boolean always) {
        if (r.garminLoginRequired()) {
            if (!loginNotified) {
                loginNotified = true;
                tray.notify("MyWhoosh2Garmin — Azione richiesta", r.summary(), true);
            }
        } else if (r.hasError()) {
            tray.notify("MyWhoosh2Garmin — Errore", r.summary(), true);
        } else if (r.synced() > 0 || always) {
            tray.notify("MyWhoosh2Garmin", r.summary(), false);
        }
    }

    private void toggleStartup() {
        boolean on = startupBox.isSelected();
        try {
            if (on) WindowsStartup.enable(); else WindowsStartup.disable();
            settings.setStartWithWindows(on);
            AppLog.info(on ? "Avvio automatico con Windows attivato" : "Avvio automatico con Windows disattivato");
        } catch (IOException ex) {
            startupBox.setSelected(!on);
            showError("Avvio con Windows", ex.getMessage());
        }
    }

    private void showError(String title, String message) {
        Alert a = new Alert(Alert.AlertType.ERROR);
        a.initOwner(stage);
        a.setTitle(title);
        a.setHeaderText(title);
        a.setContentText(message);
        a.show();
    }

    private void exit() {
        scheduler.shutdown();
        worker.shutdownNow();
        tray.remove();
        GarminCefLogin.shutdown();
        Platform.exit();
        System.exit(0);
    }
}
