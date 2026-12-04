package org.magichound.ui;

import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.shape.*;

import org.magichound.session.DashboardPreset;

import java.util.*;
import java.util.function.*;

final class CatalogTree extends VBox {
    record Entry(String key, String title) {
        public String toString() {
            return title;
        }
    }

    interface Selection {
        void set(String key, boolean on, boolean recursive);
    }

    final TreeView<Entry> tree = new TreeView<>();
    private final Map<String, TreeItem<Entry>> index = new HashMap<>();

    CatalogTree(
            Set<String> tags,
            Supplier<DashboardPreset> preset,
            Selection selection,
            Consumer<String> addPanel) {
        var root = new TreeItem<>(new Entry("", ""));

        for (String tag : tags) {
            String key = "";
            var parent = root;
            for (String part : DashboardPreset.groupKey(tag).split("::")) {
                key = key.isEmpty() ? part : key + "::" + part;
                var node = index.get(key);
                if (node == null) {
                    String label =
                            switch (part) {
                                case "client_to_server" -> "Client → Gate";
                                case "server_to_client" -> "Gate → Client";
                                default -> part;
                            };
                    node = new TreeItem<>(new Entry(key, label));
                    parent.getChildren().add(node);
                    index.put(key, node);
                }
                parent = node;
            }
        }
        root.setExpanded(true);
        for (var direction : root.getChildren()) {
            direction.setExpanded(true);
            direction.getChildren().forEach(system -> system.setExpanded(true));
        }
        tree.setRoot(root);
        tree.setShowRoot(false);
        tree.getStyleClass().add("group-tree");
        tree.setCellFactory(
                v ->
                        new TreeCell<>() {
                            private HBox row;

                            {
                                // Let the viewport determine width instead of long catalog names.
                                setPrefWidth(0);
                                setGraphicTextGap(0);
                            }

                            @Override
                            protected void layoutChildren() {
                                super.layoutChildren();
                                if (row != null) {
                                    // Tree indentation changes the left edge, never the eye column.
                                    row.resize(
                                            Math.max(
                                                    0,
                                                    getWidth()
                                                            - snappedRightInset()
                                                            - row.getLayoutX()),
                                            row.getHeight());
                                    row.layout();
                                }
                            }

                            @Override
                            protected void updateItem(Entry item, boolean empty) {
                                super.updateItem(item, empty);
                                row = null;
                                setGraphic(null);
                                setText(null);
                                setContextMenu(null);
                                setOnDragDetected(null);
                                setOnMouseClicked(null);
                                getStyleClass().removeAll("group-heading", "group-category");
                                if (empty || item == null) return;
                                int depth = item.key.split("::").length;
                                if (depth == 1) getStyleClass().add("group-heading");
                                else if (depth == 2 && !getTreeItem().isLeaf())
                                    getStyleClass().add("group-category");
                                var current = preset.get();
                                int split = item.key.lastIndexOf("::");
                                String parent = split < 0 ? "" : item.key.substring(0, split);
                                boolean blocked = !current.tracked(parent);
                                var track = eye();
                                track.setSelected(current.tracked(item.key));
                                track.setDisable(blocked);
                                track.setAccessibleText("Show " + item.title);
                                track.setTooltip(
                                        new Tooltip(
                                                blocked
                                                        ? "Hidden by a parent group. Enable that"
                                                              + " group to restore this selection."
                                                        : "Show or hide "
                                                                + item.title
                                                                + " in live and saved views."
                                                                + " Recording always saves all"
                                                                + " traffic."));
                                track.setOnAction(
                                        e -> selection.set(item.key, track.isSelected(), false));
                                // Toggling an eye must not also open a panel on a double click.
                                track.addEventHandler(
                                        MouseEvent.MOUSE_CLICKED, MouseEvent::consume);
                                var title = new Label(item.title);
                                title.setMinWidth(0);
                                title.setMaxWidth(Double.MAX_VALUE);
                                title.setTooltip(new Tooltip(item.key.replace("::", " → ")));
                                title.setOpacity(current.tracked(item.key) ? 1 : .5);
                                HBox.setHgrow(title, Priority.ALWAYS);
                                row = new HBox(8, title, track);
                                row.setMinWidth(0);
                                row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
                                setGraphic(row);
                                var panel = new MenuItem("Open in panel");
                                panel.setOnAction(e -> addPanel.accept(item.key));
                                var all = new MenuItem("Show all descendants");
                                all.setOnAction(e -> selection.set(item.key, true, true));
                                var none = new MenuItem("Hide all descendants");
                                none.setOnAction(e -> selection.set(item.key, false, true));
                                setContextMenu(new ContextMenu(panel, all, none));
                                setOnDragDetected(
                                        e -> {
                                            var board = startDragAndDrop(TransferMode.COPY);
                                            var clip = new ClipboardContent();
                                            clip.putString("hound/" + item.key);
                                            board.setContent(clip);
                                            e.consume();
                                        });
                                setOnMouseClicked(
                                        e -> {
                                            if (e.getClickCount() == 2
                                                    && e.getButton() == MouseButton.PRIMARY)
                                                addPanel.accept(item.key);
                                        });
                            }
                        });
        var search = new TextField();
        search.getStyleClass().add("group-search");
        search.setPromptText("Find a type or group");
        search.setOnAction(
                e -> {
                    String term = search.getText().trim().toLowerCase(Locale.ROOT);
                    if (term.isEmpty()) return;
                    var matches =
                            index.values().stream()
                                    .filter(
                                            n ->
                                                    n.getValue()
                                                            .title
                                                            .toLowerCase(Locale.ROOT)
                                                            .contains(term))
                                    .sorted(Comparator.comparing(n -> n.getValue().key))
                                    .toList();
                    if (matches.isEmpty()) return;
                    int position = matches.indexOf(tree.getSelectionModel().getSelectedItem());
                    var found = matches.get((position + 1) % matches.size());
                    for (var p = found.getParent(); p != null; p = p.getParent())
                        p.setExpanded(true);
                    tree.getSelectionModel().select(found);
                    tree.scrollTo(tree.getRow(found));
                });
        var title = new Label("Traffic groups");
        title.getStyleClass().add("section-title");
        getChildren().addAll(title, search, tree);
        setSpacing(7);
        setMinWidth(160);
        VBox.setVgrow(tree, Priority.ALWAYS);
    }

    private static ToggleButton eye() {
        var outline = new SVGPath();
        outline.setContent("M1 7 C5 0 13 0 17 7 C13 14 5 14 1 7 Z");
        outline.getStyleClass().add("eye-outline");
        var iris = new Circle(9, 7, 2.4);
        iris.getStyleClass().add("eye-iris");
        var icon = new StackPane(new javafx.scene.Group(outline, iris));
        icon.setMinSize(20, 16);
        icon.setPrefSize(20, 16);
        icon.setMaxSize(20, 16);
        icon.setMouseTransparent(true);
        var button = new ToggleButton();
        button.getStyleClass().add("visibility-eye");
        button.setGraphic(icon);
        button.setMinSize(24, 24);
        button.setPrefSize(24, 24);
        button.setMaxSize(24, 24);
        return button;
    }
}
