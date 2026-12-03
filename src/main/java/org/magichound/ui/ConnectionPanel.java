package org.magichound.ui;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.magichound.input.ProcessConnectionWatcher.Snapshot;

import java.nio.file.Path;

final class ConnectionPanel extends VBox {
    private final Label executable = new Label("Select the actual game executable"),
            process = new Label("No game selected"),
            adapter = new Label("Automatic"),
            capture = new Label("Select a game to prepare monitoring");
    private final Button endpoints = new Button("Connections…");
    private Snapshot snapshot;

    ConnectionPanel(Runnable select, Runnable interfaces, Runnable retry) {
        getStyleClass().add("context-panel");
        setSpacing(5);
        setPadding(new Insets(6, 14, 8, 14));
        var title = new Label("Connection");
        title.getStyleClass().add("section-title");
        var choose = new Button("Select game…");
        choose.setOnAction(e -> select.run());
        var network = new Button("Interface…");
        network.setOnAction(e -> interfaces.run());
        var again = new Button("Retry");
        again.setOnAction(e -> retry.run());
        endpoints.setDisable(true);
        endpoints.setOnAction(e -> showEndpoints());
        executable.setId("connection-executable");
        process.setId("connection-process");
        capture.setId("connection-status");
        adapter.setId("connection-interface");
        capture.setWrapText(true);
        var row = new HBox(10, title, choose, executable, network, adapter, endpoints, again);
        row.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(executable, Priority.ALWAYS);
        getChildren().addAll(row, new HBox(16, process, capture));
    }

    void target(Path path, String iface) {
        executable.setText(path == null ? "Select the actual game executable" : path.toString());
        executable.setTooltip(new Tooltip(executable.getText()));
        adapter.setText(iface);
        process.setText(path == null ? "No game selected" : "Waiting for game");
        snapshot = null;
        endpoints.setDisable(true);
    }

    void status(String text) {
        capture.setText(text);
    }

    void observed(Snapshot next) {
        snapshot = next;
        endpoints.setDisable(next.seen().isEmpty());
        process.setText(
                next.error() != null
                        ? next.error()
                        : next.pids().isEmpty()
                                ? "Waiting for game"
                                : "Game running · PID "
                                        + next.pids()
                                        + " · "
                                        + next.current().size()
                                        + " TCP / UDP sockets");
    }

    private void showEndpoints() {
        if (snapshot == null) return;
        var text = new StringBuilder();
        for (var e : snapshot.seen())
            text.append(snapshot.current().contains(e) ? "Current" : "Previously seen")
                    .append(" · PID ")
                    .append(e.pid())
                    .append(" · ")
                    .append(e.protocol())
                    .append(" · ")
                    .append(e.local())
                    .append(" → ")
                    .append(e.remote())
                    .append('\n');
        var dialog = new Dialog<Void>();
        dialog.initOwner(getScene().getWindow());
        dialog.setTitle("Game connections");
        var view = new TextArea(text.toString());
        view.setEditable(false);
        view.setPrefColumnCount(75);
        dialog.getDialogPane().setContent(view);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.showAndWait();
    }
}
