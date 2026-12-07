package com.mywhoosh2garmin.win;

import com.mywhoosh2garmin.win.core.SingleInstance;
import com.mywhoosh2garmin.win.ui.MainApp;
import javafx.application.Application;

import javax.swing.JOptionPane;

/**
 * Punto d'ingresso. Classe separata da MainApp (che estende Application) così il jar "fat"
 * con JavaFX sul classpath parte con un semplice `java -jar`.
 */
public final class Launcher {

    private Launcher() {}

    public static void main(String[] args) {
        if (!SingleInstance.acquire()) {
            JOptionPane.showMessageDialog(null,
                    "MyWhoosh2Garmin è già in esecuzione: cerca l'icona nell'area di notifica.",
                    "MyWhoosh2Garmin", JOptionPane.INFORMATION_MESSAGE);
            System.exit(0);
            return;
        }
        Application.launch(MainApp.class, args);
    }
}
