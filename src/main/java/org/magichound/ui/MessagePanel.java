package org.magichound.ui;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.*;
import javafx.collections.transformation.FilteredList;
import javafx.scene.control.*;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;

import org.magichound.session.*;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.*;

final class MessagePanel extends VBox {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
    final String key;
    final TableView<MessageRow> table = new TableView<>();
    final CheckBox track = new CheckBox("Track"), record = new CheckBox("Record");
    final Label title;
    private final FilteredList<MessageRow> items;

    MessagePanel(
            String key,
            ObservableList<MessageRow> rows,
            Consumer<MessageRow> select,
            Consumer<MessageRow> separate,
            Runnable remove,
            CatalogTree.Selection switches) {
        this.key = key;
        items = new FilteredList<>(rows, r -> DashboardPreset.includes(key, r.tag()));
        table.setItems(items);
        String leaf = key.substring(key.lastIndexOf("::") < 0 ? 0 : key.lastIndexOf("::") + 2);
        if (key.equals("server_to_client::Gate") || key.equals("server_to_client"))
            leaf = "Gate → Client";
        if (key.equals("client_to_server::Gate") || key.equals("client_to_server"))
            leaf = "Client → Gate";
        title = new Label(key.isEmpty() ? "All traffic" : leaf);
        title.setTooltip(new Tooltip(key.isEmpty() ? "All traffic" : key));
        title.getStyleClass().add("section-title");
        var close = new Button("×");
        close.setOnAction(e -> remove.run());
        var spring = new Region();
        HBox.setHgrow(spring, Priority.ALWAYS);
        track.setOnAction(e -> switches.set(key, false, track.isSelected(), false));
        record.setOnAction(e -> switches.set(key, true, record.isSelected(), false));
        var head = new HBox(8, title, spring, track, record, close);
        head.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        var indicator = column("", 25, r -> r.archived() ? "▤" : r.recorded() ? "●" : "");
        indicator.setMaxWidth(30);
        indicator.setCellFactory(
                c ->
                        new TableCell<>() {
                            protected void updateItem(String value, boolean empty) {
                                super.updateItem(value, empty);
                                setText(empty ? null : value);
                                setStyle(
                                        "▤".equals(value)
                                                ? "-fx-text-fill: lightgreen;"
                                                : "-fx-text-fill: salmon;");
                            }
                        });
        column("Time", 95, r -> TIME.format(r.time()));
        column(
                "Flow",
                54,
                r -> r.direction() == org.magichound.gate.Direction.C2S ? "C → G" : "G → C");
        column("Message", 170, MessageRow::label);
        column("Summary", 145, MessageRow::summary);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label("Waiting for messages"));
        table.getSelectionModel()
                .selectedItemProperty()
                .addListener(
                        (o, a, b) -> {
                            if (b != null) select.accept(b);
                        });
        table.setRowFactory(
                view -> {
                    var row = new TableRow<MessageRow>();
                    row.setOnMouseClicked(
                            e -> {
                                if (row.isEmpty()) return;
                                if (e.getButton() == MouseButton.SECONDARY)
                                    select.accept(row.getItem());
                                if (e.getClickCount() == 2 && e.getButton() == MouseButton.PRIMARY)
                                    separate.accept(row.getItem());
                            });
                    return row;
                });
        getChildren().addAll(head, table);
        setSpacing(6);
        VBox.setVgrow(table, Priority.ALWAYS);
        setMinHeight(150);
        getStyleClass().add("traffic-panel");
    }

    void switches(DashboardPreset preset, boolean writing) {
        track.setSelected(!preset.untracked.contains(key));
        record.setSelected(!preset.unrecorded.contains(key));
        title.setOpacity(preset.tracked(key) ? 1 : .55);
        pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("recording"), writing);
    }

    void orderControls(
            Runnable earlier, Runnable later, boolean canMoveEarlier, boolean canMoveLater) {
        var previous = new MenuItem("Move panel earlier");
        previous.setDisable(!canMoveEarlier);
        previous.setOnAction(e -> earlier.run());
        var next = new MenuItem("Move panel later");
        next.setDisable(!canMoveLater);
        next.setOnAction(e -> later.run());
        title.setContextMenu(new ContextMenu(previous, next));
    }

    void align(MessageRow row) {
        if (items.isEmpty()) return;
        int low = 0, high = items.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (items.get(mid).sequence() < row.sequence()) low = mid + 1;
            else high = mid;
        }
        int index = Math.min(low, items.size() - 1);
        if (low > 0 && low < items.size()) {
            long before =
                    Math.abs(items.get(low - 1).time().toEpochMilli() - row.time().toEpochMilli());
            long after = Math.abs(items.get(low).time().toEpochMilli() - row.time().toEpochMilli());
            if (before < after) index = low - 1;
        }
        table.scrollTo(Math.max(0, index - 3));
    }

    void follow() {
        if (!items.isEmpty()) table.scrollTo(items.size() - 1);
    }

    void resizeRows(int height, IntConsumer accept) {
        var handle = new Region();
        handle.setMinHeight(6);
        handle.setCursor(javafx.scene.Cursor.V_RESIZE);
        Tooltip.install(handle, new Tooltip("Drag to change panel height"));
        final double[] start = {0};
        handle.setOnMousePressed(e -> start[0] = e.getScreenY());
        handle.setOnMouseReleased(
                e -> {
                    int change = (int) Math.round((e.getScreenY() - start[0]) / 100.0);
                    if (change != 0) accept.accept(Math.clamp(height + change, 1, 16));
                });
        getChildren().add(handle);
    }

    private TableColumn<MessageRow, String> column(
            String title, int width, Function<MessageRow, String> value) {
        var col = new TableColumn<MessageRow, String>(title);
        col.setSortable(false);
        col.setPrefWidth(width);
        col.setCellValueFactory(v -> new ReadOnlyStringWrapper(value.apply(v.getValue())));
        table.getColumns().add(col);
        return col;
    }
}
