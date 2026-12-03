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
        var bar = new HBox(8, title, selector, copy);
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
    }

    void followStageOf(MessageInspector other) {
        var stage = other.selector.getValue();
        if (sections.containsKey(stage)) selector.setValue(stage);
    }

    void show(MessageRow row, CaptureSession.Inspection detail) {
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
}
