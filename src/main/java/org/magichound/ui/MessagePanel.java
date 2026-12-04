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
    final Label timestamp = new Label("—");
    final Label title;
    final HBox header;
    private final FilteredList<MessageRow> items;

    MessagePanel(
            String key,
            ObservableList<MessageRow> rows,
            Consumer<MessageRow> select,
            Consumer<MessageRow> separate,
            Runnable remove) {
        this.key = key;
        items = new FilteredList<>(rows, r -> r.matches(key));
        table.setItems(items);
        String leaf = key.substring(key.lastIndexOf("::") < 0 ? 0 : key.lastIndexOf("::") + 2);
        if (key.equals("server_to_client::Gate") || key.equals("server_to_client"))
            leaf = "Gate → Client";
        if (key.equals("client_to_server::Gate") || key.equals("client_to_server"))
            leaf = "Client → Gate";
        title = new Label(key.isEmpty() ? "All traffic" : leaf);
        title.setTooltip(new Tooltip(key.isEmpty() ? "All traffic" : key));
        title.getStyleClass().add("panel-title");
        title.setMinWidth(0);
        var close = new Button("×");
        close.getStyleClass().add("panel-close");
        close.setCursor(javafx.scene.Cursor.HAND);
        close.setTooltip(new Tooltip("Close this view"));
        close.setOnAction(e -> remove.run());
        timestamp.getStyleClass().add("panel-time");
        timestamp.setMinWidth(Region.USE_PREF_SIZE);
        var spring = new Region();
        HBox.setHgrow(spring, Priority.ALWAYS);
        header = new HBox(5, title, spring, timestamp, close);
        header.getStyleClass().add("panel-header");
        header.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        directionColumn();
        column("Message", 170, MessageRow::label);
        column("Summary", 145, MessageRow::summary);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setMinSize(0, 0);
        table.setFixedCellSize(24);
        table.setPlaceholder(new Label("Waiting for messages"));
        table.getSelectionModel()
                .selectedItemProperty()
                .addListener(
                        (o, a, b) -> {
                            updateTime();
                            if (b != null) select.accept(b);
                        });
        items.addListener((ListChangeListener<MessageRow>) change -> updateTime());
        updateTime();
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
        getChildren().addAll(header, table);
        setSpacing(2);
        VBox.setVgrow(table, Priority.ALWAYS);
        setMinSize(0, 96);
        getStyleClass().add("traffic-panel");
    }

    void switches(DashboardPreset preset) {
        items.setPredicate(row -> row.matches(key) && preset.tracked(row));
        title.setOpacity(preset.tracked(key) ? 1 : .55);
    }

    void orderControls(
            Runnable earlier, Runnable later, boolean canMoveEarlier, boolean canMoveLater) {
        var previous = new MenuItem("Move view up");
        previous.setDisable(!canMoveEarlier);
        previous.setOnAction(e -> earlier.run());
        var next = new MenuItem("Move view down");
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

    private void updateTime() {
        var selected = table.getSelectionModel().getSelectedItem();
        var row = selected != null ? selected : items.isEmpty() ? null : items.getLast();
        timestamp.setText(row == null ? "—" : TIME.format(row.time()));
        timestamp.setTooltip(
                row == null
                        ? new Tooltip("No messages")
                        : new Tooltip(
                                (selected == null ? "Latest message: " : "Selected message: ")
                                        + row.time()));
    }

    private void directionColumn() {
        var direction = new TableColumn<MessageRow, org.magichound.gate.Direction>("");
        direction.setMinWidth(26);
        direction.setPrefWidth(26);
        direction.setMaxWidth(26);
        direction.setResizable(false);
        direction.setSortable(false);
        direction.setCellValueFactory(
                v -> new javafx.beans.property.ReadOnlyObjectWrapper<>(v.getValue().direction()));
        direction.setCellFactory(
                column ->
                        new TableCell<>() {
                            private final javafx.scene.shape.SVGPath arrow =
                                    new javafx.scene.shape.SVGPath();
                            private final StackPane icon = new StackPane(arrow);

                            {
                                arrow.setContent("M1 5 H10 V1 L16 7 L10 13 V9 H1 Z");
                                icon.setMinSize(18, 14);
                                icon.setPrefSize(18, 14);
                                icon.setMaxSize(18, 14);
                                setAlignment(javafx.geometry.Pos.CENTER);
                                getStyleClass().add("flow-cell");
                            }

                            @Override
                            protected void updateItem(
                                    org.magichound.gate.Direction value, boolean empty) {
                                super.updateItem(value, empty);
                                setText(null);
                                setGraphic(null);
                                setTooltip(null);
                                setAccessibleText(null);
                                if (empty || value == null) return;
                                boolean incoming = value == org.magichound.gate.Direction.S2C;
                                arrow.setRotate(incoming ? 0 : 180);
                                arrow.getStyleClass().setAll(incoming ? "flow-in" : "flow-out");
                                String description =
                                        incoming
                                                ? "Incoming: server → game"
                                                : "Outgoing: game → server";
                                setTooltip(new Tooltip(description));
                                setAccessibleText(description);
                                setGraphic(icon);
                            }
                        });
        table.getColumns().add(direction);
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
