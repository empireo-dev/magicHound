package org.magichound.ui;

import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;

import org.magichound.session.*;

final class MessageInspector extends VBox {
    private final Label title = new Label("Message inspector");
    private final ComboBox<String> selector = new ComboBox<>();
    private final TextArea text = new TextArea();
    private java.util.Map<String, String> sections = java.util.Map.of();
    private final Button transport = new Button("Raw transport");
    private CaptureSession.Inspection current;

    MessageInspector(Runnable separate) {
        title.getStyleClass().add("section-title");
        text.setEditable(false);
        text.setWrapText(true);
        text.getStyleClass().add("inspector-text");
        selector.setOnAction(e -> jump());
        var copy = new Button("Copy stage");
        copy.setOnAction(
                e -> {
                    var value = sections.get(selector.getValue());
                    if (value != null) {
                        var content = new ClipboardContent();
                        content.putString(value);
                        Clipboard.getSystemClipboard().setContent(content);
                    }
                });
        transport.setId("transport-packets");
        transport.setDisable(true);
        transport.setOnAction(e -> showTransport());
        var bar = new HBox(8, title, selector, copy, transport);
        if (separate != null) {
            var detach = new Button("Open window");
            detach.setOnAction(e -> separate.run());
            bar.getChildren().add(detach);
        }
        bar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        getChildren().addAll(bar, text);
        setSpacing(6);
        VBox.setVgrow(text, Priority.ALWAYS);
    }

    private void jump() {
        var key = selector.getValue();
        if (key == null) return;
        int offset = 0;
        for (var part : sections.entrySet()) {
            if (part.getKey().equals(key)) {
                final int start = offset;
                var selectedSections = sections;
                javafx.application.Platform.runLater(
                        () -> {
                            var scene = text.getScene();
                            if (scene == null) return;
                            // TextArea calculates its scroll range during the next layout pulse.
                            scene.addPostLayoutPulseListener(
                                    new Runnable() {
                                        public void run() {
                                            scene.removePostLayoutPulseListener(this);
                                            if (sections != selectedSections
                                                    || !key.equals(selector.getValue())) return;
                                            var skin =
                                                    (javafx.scene.control.skin.TextAreaSkin)
                                                            text.getSkin();
                                            double top =
                                                    text.getScrollTop()
                                                            + skin.getCharacterBounds(start)
                                                                    .getMinY();
                                            text.setScrollTop(Math.max(0, top - 4));
                                        }
                                    });
                            javafx.application.Platform.requestNextPulse();
                        });
                return;
            }
            offset += part.getKey().length() + part.getValue().length() + 3;
        }
    }

    void clear() {
        title.setText("Message inspector");
        sections = java.util.Map.of();
        selector.getItems().clear();
        text.clear();
        current = null;
        transport.setDisable(true);
    }

    void followStageOf(MessageInspector other) {
        var stage = other.selector.getValue();
        if (sections.containsKey(stage)) selector.setValue(stage);
    }

    void show(MessageRow row, CaptureSession.Inspection detail) {
        current = detail;
        transport.setDisable(detail.transportPackets().isEmpty());
        title.setText(
                "#"
                        + row.sequence()
                        + "  "
                        + (detail.decoded() == null ? row.label() : detail.decoded().label()));
        sections = InspectorText.stages(detail);
        var body = new StringBuilder();
        sections.forEach(
                (name, value) -> body.append(name).append('\n').append(value).append("\n\n"));
        text.setText(body.toString());
        selector.getItems().setAll(sections.keySet());
        selector.getSelectionModel().selectLast();
        jump();
    }

    private void showTransport() {
        if (current == null || current.transportPackets().isEmpty()) return;
        var table = new TableView<SessionStore.TransportPacket>();
        table.setId("transport-packet-table");
        table.getItems().setAll(current.transportPackets());
        column(table, "Record", p -> Long.toString(p.source().sequence()));
        column(table, "Time", p -> String.valueOf(p.source().time()));
        column(table, "Flow", p -> p.source().direction().name());
        column(table, "Transport role", SessionStore.TransportPacket::role);
        column(
                table,
                "Bytes",
                p ->
                        p.source().bytes() == null
                                ? "Unavailable"
                                : Integer.toString(p.source().bytes().length));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        var bytes = new TextArea();
        bytes.setId("transport-packet-bytes");
        bytes.setEditable(false);
        bytes.setWrapText(true);
        table.getSelectionModel()
                .selectedItemProperty()
                .addListener(
                        (o, a, b) -> {
                            if (b != null)
                                bytes.setText(
                                        b.role() + "\n" + InspectorText.formatPacket(b.source()));
                        });
        var split = new SplitPane(table, bytes);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        var root =
                new VBox(
                        8,
                        new Label(
                                "Original packets for this connection · "
                                        + table.getItems().size()
                                        + " retained packets"),
                        split);
        root.setPadding(new javafx.geometry.Insets(12));
        VBox.setVgrow(split, Priority.ALWAYS);
        var window = new javafx.stage.Stage();
        window.initOwner(getScene().getWindow());
        window.setTitle("Raw transport");
        window.setScene(new javafx.scene.Scene(root, 950, 650));
        table.getSelectionModel().selectFirst();
        window.show();
    }

    private static void column(
            TableView<SessionStore.TransportPacket> table,
            String name,
            java.util.function.Function<SessionStore.TransportPacket, String> value) {
        var column = new TableColumn<SessionStore.TransportPacket, String>(name);
        column.setCellValueFactory(
                row ->
                        new javafx.beans.property.ReadOnlyStringWrapper(
                                value.apply(row.getValue())));
        table.getColumns().add(column);
    }
}
