package org.magichound.ui;

import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;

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
        void set(String key, boolean record, boolean on, boolean recursive);
    }

    final TreeView<Entry> tree = new TreeView<>();
    private final Map<String, TreeItem<Entry>> index = new HashMap<>();

    CatalogTree(
            Set<String> tags,
            Supplier<DashboardPreset> preset,
            Selection selection,
            Consumer<String> addPanel) {
        var root = new TreeItem<>(new Entry("", "All traffic"));
        index.put("", root);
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
        tree.setCellFactory(
                v ->
                        new TreeCell<>() {
                            @Override
                            protected void updateItem(Entry item, boolean empty) {
                                super.updateItem(item, empty);
                                setGraphic(null);
                                setText(null);
                                setContextMenu(null);
                                if (empty || item == null) return;
                                var track = new CheckBox();
                                var record = new CheckBox();
                                track.setTooltip(new Tooltip("Track"));
                                record.setTooltip(new Tooltip("Record"));
                                track.setSelected(!preset.get().untracked.contains(item.key));
                                record.setSelected(!preset.get().unrecorded.contains(item.key));
                                track.setOnAction(
                                        e ->
                                                selection.set(
                                                        item.key,
                                                        false,
                                                        track.isSelected(),
                                                        false));
                                record.setOnAction(
                                        e ->
                                                selection.set(
                                                        item.key,
                                                        true,
                                                        record.isSelected(),
                                                        false));
                                var title = new Label(item.title);
                                title.setOpacity(preset.get().tracked(item.key) ? 1 : .5);
                                setGraphic(new HBox(6, track, record, title));
                                var panel = new MenuItem("Open in panel");
                                panel.setOnAction(e -> addPanel.accept(item.key));
                                var all = new MenuItem("Track and record all descendants");
                                all.setOnAction(e -> selection.set(item.key, true, true, true));
                                var none = new MenuItem("Disable all descendants");
                                none.setOnAction(e -> selection.set(item.key, false, false, true));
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
        getChildren().addAll(title, search, new Label("Track   Record"), tree);
        setSpacing(7);
        setMinWidth(160);
        VBox.setVgrow(tree, Priority.ALWAYS);
    }
}
