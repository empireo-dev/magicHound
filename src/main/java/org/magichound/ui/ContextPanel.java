package org.magichound.ui;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.magichound.gate.*;
import org.magichound.input.GateDiscovery;

/** Protocol context only. Capture configuration lives in ConnectionPanel. */
final class ContextPanel extends HBox {
    private final Label endpoint = value("connection"),
            transport = value("transport"),
            status = value("status"),
            seed = value("seed"),
            key = value("key"),
            salts = value("salts");
    private String liveConnection;

    ContextPanel() {
        getStyleClass().add("context-panel");
        setSpacing(14);
        setPadding(new Insets(6, 14, 8, 14));
        setAlignment(Pos.CENTER_LEFT);
        var title = new Label("Gate Context");
        title.getStyleClass().add("section-title");
        getChildren()
                .addAll(
                        title,
                        field("Endpoint", endpoint),
                        field("Transport", transport),
                        field("Status", status),
                        field("Gateway seed", seed),
                        field("Session key", key),
                        field("RPC salts", salts));
        reset("Waiting for Gate handshake");
    }

    private static Label value(String id) {
        var label = new Label();
        label.setId("context-" + id);
        var tip = new Tooltip();
        tip.textProperty().bind(label.textProperty());
        label.setTooltip(tip);
        return label;
    }

    private VBox field(String name, Label value) {
        var title = new Label(name);
        title.getStyleClass().add("context-heading");
        var box = new VBox(3, title, value);
        box.setMinWidth(60);
        HBox.setHgrow(box, Priority.ALWAYS);
        return box;
    }

    void reset(String text) {
        liveConnection = null;
        endpoint.setText("—");
        transport.setText("—");
        status.setText(text);
        seed.setText("—");
        key.setText("Waiting for key");
        salts.setText("—");
    }

    void detected(GateDiscovery.Status next) {
        if (!next.connection().equals(liveConnection)) salts.setText("—");
        liveConnection = next.connection();
        endpoint.setText(next.remote().isBlank() ? "—" : next.remote());
        transport.setText(next.remote().isBlank() ? "—" : "TCP");
        status.setText(next.state());
        seed.setText(next.seed() == null ? "—" : next.seed().toString());
        key.setText(next.key() ? "Received · UDP 52000" : "Waiting · UDP 52000");
    }

    void keySource(String text) {
        key.setText(text);
    }

    void readable(String id, GateConnectionContext context) {
        if (liveConnection == null) endpoint.setText(id);
        salts.setText(
                "C→S "
                        + context.salts().getOrDefault(Direction.C2S, "—")
                        + "   S→C "
                        + context.salts().getOrDefault(Direction.S2C, "—"));
    }

    void review(String id, GateConnectionContext context) {
        reset("Saved message context");
        key.setText("Not needed for saved frames");
        readable(id, context);
    }
}
