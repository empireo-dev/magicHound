package org.magichound.ui;

import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

import org.magichound.session.MessageRow;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

final class RecordScrubber extends VBox {
    private static final DateTimeFormatter CLOCK =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
    private final List<MessageRow> visible;
    private List<Long> pauses = List.of();
    private final Slider slider = new Slider();
    private final Canvas marks = new Canvas(1, 5);
    private final Label first = new Label(), position = new Label(), last = new Label();
    private boolean programmatic;

    RecordScrubber(List<MessageRow> visible, Consumer<MessageRow> navigate) {
        this.visible = visible;
        slider.setBlockIncrement(1);
        slider.valueProperty()
                .addListener(
                        (o, old, value) -> {
                            if (programmatic || visible.isEmpty()) return;
                            var row =
                                    visible.get(
                                            Math.clamp(
                                                    (int) Math.round(value.doubleValue()),
                                                    0,
                                                    visible.size() - 1));
                            position.setText(clock(row));
                            navigate.accept(row);
                        });
        marks.widthProperty().bind(slider.widthProperty());
        slider.widthProperty().addListener((o, a, b) -> draw());
        position.setMaxWidth(Double.MAX_VALUE);
        position.setAlignment(Pos.CENTER);
        HBox.setHgrow(position, Priority.ALWAYS);
        var labels = new HBox(first, position, last);
        getChildren().addAll(marks, slider, labels);
    }

    void pauses(List<Long> values) {
        pauses = values;
        draw();
    }

    void update() {
        programmatic = true;
        slider.setMax(Math.max(0, visible.size() - 1));
        slider.setDisable(visible.isEmpty());
        programmatic = false;
        first.setText(visible.isEmpty() ? "" : CLOCK.format(visible.getFirst().time()));
        last.setText(visible.isEmpty() ? "" : CLOCK.format(visible.getLast().time()));
        if (visible.isEmpty()) position.setText("");
        draw();
    }

    void point(MessageRow row) {
        int at =
                Collections.binarySearch(
                        visible, row, Comparator.comparingLong(MessageRow::sequence));
        if (at >= 0) {
            programmatic = true;
            slider.setValue(at);
            programmatic = false;
            position.setText(clock(row));
        }
    }

    private static String clock(MessageRow row) {
        return "#" + row.sequence() + "   " + CLOCK.format(row.time());
    }

    private void draw() {
        var g = marks.getGraphicsContext2D();
        double width = marks.getWidth();
        g.clearRect(0, 0, width, 5);
        g.setFill(Color.SALMON);
        if (visible.size() < 2) return;
        for (long seq : pauses) {
            if (seq < visible.getFirst().sequence() || seq >= visible.getLast().sequence())
                continue;
            int low = 0, high = visible.size();
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (visible.get(mid).sequence() <= seq) low = mid + 1;
                else high = mid;
            }
            double x = 7 + (width - 14) * (low - .5) / (visible.size() - 1);
            g.fillOval(x - 2, 0, 4, 4);
        }
    }
}
