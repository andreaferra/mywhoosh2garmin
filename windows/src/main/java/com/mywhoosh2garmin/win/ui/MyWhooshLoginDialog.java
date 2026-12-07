package com.mywhoosh2garmin.win.ui;

import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.stage.Window;

import java.util.Optional;

/** Chiede email e password MyWhoosh. La password non viene salvata: si salva solo il token. */
public final class MyWhooshLoginDialog {

    public record Credentials(String email, String password) {}

    private MyWhooshLoginDialog() {}

    public static Optional<Credentials> ask(Window owner) {
        Dialog<Credentials> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Accedi a MyWhoosh");
        dialog.setHeaderText("Credenziali del tuo account MyWhoosh");

        ButtonType login = new ButtonType("Accedi", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(login, ButtonType.CANCEL);

        TextField email = new TextField();
        email.setPromptText("email");
        PasswordField password = new PasswordField();
        password.setPromptText("password");

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(10);
        grid.setPadding(new Insets(16));
        grid.addRow(0, new Label("Email"), email);
        grid.addRow(1, new Label("Password"), password);
        dialog.getDialogPane().setContent(grid);

        Node loginButton = dialog.getDialogPane().lookupButton(login);
        loginButton.disableProperty().bind(email.textProperty().isEmpty().or(password.textProperty().isEmpty()));
        dialog.setOnShown(e -> email.requestFocus());

        dialog.setResultConverter(b -> b == login ? new Credentials(email.getText().trim(), password.getText()) : null);
        return dialog.showAndWait();
    }
}
