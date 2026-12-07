package com.mywhoosh2garmin.win.ui;

import com.mywhoosh2garmin.win.core.AppLog;

import java.awt.AWTException;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.Graphics2D;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;

/**
 * Icona nell'area di notifica di Windows (AWT, senza JavaFX) con menu e notifiche.
 * Tutto ciò che tocca AWT gira sull'EDT; le callback vanno rimandate al thread JavaFX dal chiamante.
 */
public final class TrayManager {

    private final Runnable onOpen;
    private final Runnable onSyncNow;
    private final Runnable onExit;
    private volatile TrayIcon icon;

    public TrayManager(Runnable onOpen, Runnable onSyncNow, Runnable onExit) {
        this.onOpen = onOpen;
        this.onSyncNow = onSyncNow;
        this.onExit = onExit;
    }

    /** @return true se l'icona è stata aggiunta (blocca finché AWT non ha finito) */
    public boolean install() {
        if (!SystemTray.isSupported()) {
            AppLog.warn("Area di notifica non disponibile: chiudendo la finestra l'app si chiude");
            return false;
        }
        boolean[] ok = {false};
        try {
            EventQueue.invokeAndWait(() -> {
                PopupMenu menu = new PopupMenu();
                MenuItem open = new MenuItem("Apri");
                open.addActionListener(e -> onOpen.run());
                MenuItem sync = new MenuItem("Sincronizza ora");
                sync.addActionListener(e -> onSyncNow.run());
                MenuItem exit = new MenuItem("Esci");
                exit.addActionListener(e -> onExit.run());
                menu.add(open);
                menu.add(sync);
                menu.addSeparator();
                menu.add(exit);

                TrayIcon t = new TrayIcon(drawIcon(), "MyWhoosh2Garmin", menu);
                t.setImageAutoSize(true);
                t.addActionListener(e -> onOpen.run()); // doppio clic
                try {
                    SystemTray.getSystemTray().add(t);
                    icon = t;
                    ok[0] = true;
                } catch (AWTException e) {
                    AppLog.warn("Impossibile aggiungere l'icona di notifica: " + e.getMessage());
                }
            });
        } catch (Exception e) {
            AppLog.warn("Area di notifica non disponibile: " + e.getMessage());
        }
        return ok[0];
    }

    public boolean isInstalled() {
        return icon != null;
    }

    public void notify(String title, String message, boolean error) {
        TrayIcon t = icon;
        if (t == null) return;
        EventQueue.invokeLater(() -> t.displayMessage(title, message,
                error ? TrayIcon.MessageType.ERROR : TrayIcon.MessageType.INFO));
    }

    public void remove() {
        TrayIcon t = icon;
        icon = null;
        if (t != null) EventQueue.invokeLater(() -> SystemTray.getSystemTray().remove(t));
    }

    /** Icona disegnata a codice: cerchio arancio con una freccia, niente file di risorse. */
    static BufferedImage drawIcon() {
        int s = 64;
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0xFF6B1A));
        g.fillOval(2, 2, s - 4, s - 4);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(6, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(16, 32, 46, 32);
        g.drawLine(36, 21, 47, 32);
        g.drawLine(36, 43, 47, 32);
        g.dispose();
        return img;
    }
}
