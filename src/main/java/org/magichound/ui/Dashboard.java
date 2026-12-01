package org.magichound.ui;

import javafx.animation.*;
import javafx.application.*;
import javafx.collections.*;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.stage.*;
import javafx.util.Duration;

import org.magichound.catalog.MessageCatalog;
import org.magichound.input.*;
import org.magichound.session.*;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

public final class Dashboard extends Application {
    @FunctionalInterface
    private interface Action {
        void run() throws Exception;
    }

    private Stage stage;
    private MessageCatalog catalog;
    private Workspace workspace;
    private CatalogTree tree;
    private final ObservableList<MessageRow> rows = FXCollections.observableArrayList();
    private final List<MessagePanel> panels = new ArrayList<>();
    private final List<MessageRow> visible = new ArrayList<>();
    private final PanelGrid grid = new PanelGrid();
    private StreamInput streamInput;
    private SetupHistory setupHistory;
    private final Label state = new Label();
    private final Button record = new Button(),
            track = new Button(),
            sample = new Button("Synthetic run");
    private final CheckBox sync = new CheckBox("Sync scroll"), follow = new CheckBox("Autoscroll");
    private final RecordScrubber scrub =
            new RecordScrubber(
                    visible,
                    row -> {
                        stopFollow();
                        align(row);
                        inspect(row);
                    });
    private final MessageInspector inspector = new MessageInspector(() -> detach());
    private MessageRow selected;
    private CaptureSession.Inspection inspection;
    private boolean resumePrompt, sourcing;
    private Timeline playback;
    private final java.util.Set<Stage> inspectors = new HashSet<>();

    private CaptureSession run() {
        return workspace.run;
    }

    @Override
    public void start(Stage window) throws Exception {
        stage = window;
        catalog = new MessageCatalog();
        String override = System.getProperty("magichound.workspace");
        Path root =
                override == null
                        ? Path.of(System.getProperty("user.home"), ".magic-hound")
                        : Path.of(override).toAbsolutePath();
        workspace = new Workspace(root, catalog);
        setupHistory = new SetupHistory(root.resolve("setup-history.json"));
        setupHistory.remember(run().preset);
        tree = new CatalogTree(run().tags(), () -> run().preset, this::change, this::addPanel);
        var split = new SplitPane(tree, workArea());
        split.setDividerPositions(.24);
        var border = new BorderPane(split);
        border.setTop(toolbar());
        border.setBottom(state);
        BorderPane.setMargin(state, new Insets(4, 12, 6, 12));
        var scene = new Scene(border, 1280, 800);
        scene.getStylesheets().add(getClass().getResource("/dashboard.css").toExternalForm());
        stage.setScene(scene);
        stage.setMinWidth(860);
        stage.setMinHeight(540);
        reload();
        stage.show();
        if (getParameters() != null && !getParameters().getRaw().isEmpty()) {
            var requested = Path.of(getParameters().getRaw().getFirst());
            act(() -> replace(requested));
        }
    }

    private VBox toolbar() {
        var session = new MenuButton("Session");
        session.getItems()
                .addAll(
                        menu("Open…", () -> replace(choose("Open session", "*.mhs", false, null))),
                        menu("Save", () -> save(false)),
                        menu("Save as…", () -> save(true)),
                        menu("Discard working session…", () -> replace(null, true)));
        var preset = new MenuButton("Setup");
        var back = menu("Previous setup", () -> restoreSetup(-1));
        var forward = menu("Next setup", () -> restoreSetup(1));
        preset.setOnShowing(
                e -> {
                    back.setDisable(!setupHistory.canMove(-1));
                    forward.setDisable(!setupHistory.canMove(1));
                });
        preset.getItems().addAll(back, forward, new SeparatorMenuItem());
        preset.getItems()
                .addAll(
                        menu(
                                "Save preset…",
                                () -> {
                                    var path =
                                            choose("Save preset", "*.json", true, "dashboard.json");
                                    if (path != null) Files.writeString(path, run().preset.json());
                                }),
                        menu(
                                "Load preset…",
                                () -> {
                                    var path = choose("Load preset", "*.json", false, null);
                                    if (path != null)
                                        apply(DashboardPreset.parse(Files.readString(path)));
                                }),
                        menu(
                                "Load setup from saved session",
                                () -> {
                                    if (workspace.destination == null)
                                        throw new IOException("Save or open a session first");
                                    apply(SessionStore.preset(workspace.destination));
                                }),
                        menu("Discovery setup", () -> apply(new DashboardPreset())));
        var source = new MenuButton("Input");
        source.getItems()
                .addAll(
                        menu("Capture readable TCP…", () -> packetSource(true)),
                        menu("Open readable TCP capture…", () -> packetSource(false)));
        source.getItems()
                .add(
                        menu(
                                "Read Gate stream…",
                                () -> {
                                    var path = choose("Read Gate stream", "*.ndjson", false, null);
                                    if (path != null && beginStream())
                                        readStream(Files.newInputStream(path));
                                }));
        source.getItems()
                .addAll(
                        menu(
                                "Read standard input",
                                () -> {
                                    if (beginStream()) readStream(System.in);
                                }),
                        menu(
                                "Stop input",
                                () -> {
                                    if (sourcing) finishSource();
                                }));
        var brand = new Label("Magic Hound");
        brand.getStyleClass().add("brand");
        record.getStyleClass().add("primary");
        record.setOnAction(
                e ->
                        act(
                                () -> {
                                    if (!run().recording() && !allowResume()) return;
                                    if (!run().recording() && workspace.name == null) {
                                        var dialog =
                                                new TextInputDialog(
                                                        "Gate "
                                                                + LocalDateTime.now()
                                                                        .withNano(0)
                                                                        .toString()
                                                                        .replace(':', '-'));
                                        dialog.setHeaderText("Name this research run");
                                        var response = dialog.showAndWait();
                                        if (response.isEmpty()) return;
                                        workspace.name = response.get().trim();
                                        workspace.persist();
                                    }
                                    run().recording(!run().recording());
                                    scrub.pauses(run().pauses());
                                    refresh();
                                }));
        track.setOnAction(
                e ->
                        act(
                                () -> {
                                    if (!run().tracking() && !allowResume()) return;
                                    run().tracking(!run().tracking());
                                    scrub.pauses(run().pauses());
                                    refresh();
                                }));
        sample.setOnAction(e -> act(this::play));
        var spring = new Region();
        HBox.setHgrow(spring, Priority.ALWAYS);
        var bar = new HBox(8, brand, session, source, preset, spring, sample, track, record);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("toolbar");
        return new VBox(bar);
    }

    private Pane workArea() {
        grid.setHgap(8);
        grid.setVgap(8);
        var scroll = new ScrollPane(grid);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scroll.viewportBoundsProperty()
                .addListener(
                        (obs, old, bounds) -> {
                            if (grid.fitWidth(bounds.getWidth()))
                                grid.arrange(panels, run().preset);
                        });
        scroll.setOnDragOver(
                e -> {
                    if (e.getDragboard().hasString()
                            && e.getDragboard().getString().startsWith("hound/"))
                        e.acceptTransferModes(TransferMode.COPY);
                });
        scroll.setOnDragDropped(
                e -> {
                    String data = e.getDragboard().getString();
                    if (data != null && data.startsWith("hound/")) {
                        addPanel(data.substring(6));
                        e.setDropCompleted(true);
                    }
                });
        sync.setOnAction(
                e ->
                        act(
                                () -> {
                                    run().preset.sync = sync.isSelected();
                                    workspace.persist();
                                }));
        follow.setOnAction(
                e ->
                        act(
                                () -> {
                                    run().preset.follow = follow.isSelected();
                                    if (follow.isSelected()) liveEdge();
                                    workspace.persist();
                                }));
        HBox.setHgrow(scrub, Priority.ALWAYS);
        var nav = new HBox(10, scrub, sync, follow);
        nav.setAlignment(Pos.CENTER_LEFT);
        var feeds = new VBox(7, scroll, nav);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        var split = new SplitPane(feeds, inspector);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(.66);
        var area = new VBox(split);
        VBox.setVgrow(split, Priority.ALWAYS);
        return area;
    }

    private void reload() throws Exception {
        rows.setAll(run().recordedRows());
        scrub.pauses(run().pauses());
        inspector.clear();
        selected = null;
        inspection = null;
        rebuildPanels();
        refresh();
    }

    private void rebuildPanels() {
        panels.clear();
        var preset = run().preset;
        for (String group : preset.panels) {
            var panel =
                    new MessagePanel(
                            group,
                            rows,
                            this::inspect,
                            r -> {
                                inspect(r);
                                detach();
                            },
                            () -> {
                                run().preset.panels.remove(group);
                                layoutChanged();
                            },
                            this::change);
            panel.resizeRows(
                    preset.heights.getOrDefault(group, 1),
                    height -> {
                        run().preset.heights.put(group, height);
                        layoutChanged();
                    });
            panels.add(panel);
            panel.orderControls(
                    () -> movePanel(group, -1),
                    () -> movePanel(group, 1),
                    !group.equals(preset.panels.getFirst()),
                    !group.equals(preset.panels.getLast()));
            panel.table.addEventFilter(
                    ScrollEvent.SCROLL,
                    e -> {
                        if (e.getDeltaY() == 0) return;
                        stopFollow();
                        if (sync.isSelected()) Platform.runLater(() -> syncFrom(panel));
                    });
        }
        grid.arrange(panels, preset);
        tree.tree.refresh();
        rebuildVisible();
        sync.setSelected(preset.sync);
        follow.setSelected(preset.follow);
    }

    private void syncFrom(MessagePanel source) {
        var view = source.table;
        var cells =
                view.lookupAll(".table-row-cell").stream()
                        .filter(n -> n instanceof TableRow<?>)
                        .map(n -> (TableRow<?>) n)
                        .filter(
                                r ->
                                        !r.isEmpty()
                                                && r.isVisible()
                                                && r.localToScene(r.getBoundsInLocal()).getMinY()
                                                        >= view.localToScene(
                                                                        view.getBoundsInLocal())
                                                                .getMinY()
                                                && r.localToScene(r.getBoundsInLocal()).getMinY()
                                                        < view.localToScene(view.getBoundsInLocal())
                                                                .getMaxY())
                        .sorted(Comparator.comparingInt(TableRow::getIndex))
                        .toList();
        if (cells.isEmpty()) return;
        var row = (MessageRow) cells.get(Math.min(3, cells.size() - 1)).getItem();
        for (var p : panels) if (p != source) p.align(row);
        point(row);
    }

    private void stopFollow() {
        if (run().preset.follow) {
            run().preset.follow = false;
            follow.setSelected(false);
        }
    }

    private void align(MessageRow row) {
        panels.forEach(p -> p.align(row));
        scrub.point(row);
    }

    private void point(MessageRow row) {
        scrub.point(row);
    }

    private void liveEdge() {
        if (visible.isEmpty()) return;
        panels.forEach(MessagePanel::follow);
        point(visible.getLast());
    }

    private void rebuildVisible() {
        visible.clear();
        for (var row : rows) if (displayed(row)) visible.add(row);
        range();
    }

    private boolean displayed(MessageRow row) {
        return panels.stream().anyMatch(p -> DashboardPreset.includes(p.key, row.tag()));
    }

    private void range() {
        scrub.update();
        if (run().preset.follow) liveEdge();
    }

    private void addPanel(String key) {
        if (!run().preset.panels.contains(key)) {
            run().preset.panels.add(key);
            layoutChanged();
        }
    }

    private void layoutChanged() {
        act(
                () -> {
                    workspace.persist();
                    rebuildPanels();
                    refresh();
                });
    }

    private void movePanel(String key, int delta) {
        var order = run().preset.panels;
        int from = order.indexOf(key);
        int to = from + delta;
        if (from < 0 || to < 0 || to >= order.size()) return;
        Collections.swap(order, from, to);
        layoutChanged();
    }

    private void change(String key, boolean recording, boolean on, boolean recursive) {
        act(
                () -> {
                    var next = DashboardPreset.parse(run().preset.json());
                    next.select(key, recording, on);
                    if (recursive)
                        for (String tag : run().tags())
                            if (DashboardPreset.includes(key, tag)) {
                                String path = "";
                                for (String part : tag.split("::")) {
                                    path = path.isEmpty() ? part : path + "::" + part;
                                    if (DashboardPreset.includes(key, path))
                                        next.select(path, recording, on);
                                }
                            }
                    run().applyPreset(next);
                    workspace.persist();
                    tree.tree.refresh();
                    refresh();
                });
    }

    private void apply(DashboardPreset preset) throws Exception {
        setupHistory.remember(run().preset);
        setupHistory.remember(preset);
        setSetup(preset);
    }

    private void restoreSetup(int step) throws Exception {
        setSetup(setupHistory.move(step));
    }

    private void setSetup(DashboardPreset preset) throws Exception {
        run().applyPreset(preset);
        workspace.persist();
        rebuildPanels();
        refresh();
    }

    private void inspect(MessageRow row) {
        act(
                () -> {
                    var current = run().inspect(row);
                    run().pin(row.sequence());
                    if (selected != null) evict(run().release(selected.sequence()));
                    inspection = current;
                    selected = row.interpreted(current.decoded());
                    if (!selected.equals(row)) {
                        int index =
                                Collections.binarySearch(
                                        rows, row, Comparator.comparingLong(MessageRow::sequence));
                        if (index >= 0) rows.set(index, selected);
                        rebuildVisible();
                    }
                    inspector.show(selected, inspection);
                    point(selected);
                });
    }

    private void detach() {
        if (selected == null || inspection == null) return;
        var popup = new Stage();
        popup.initOwner(stage);
        var pane = new MessageInspector(null);
        pane.setPadding(new Insets(12));
        pane.show(selected, inspection);
        pane.followStageOf(inspector);
        var scene = new Scene(pane, 740, 510);
        scene.getStylesheets().addAll(stage.getScene().getStylesheets());
        popup.setScene(scene);
        popup.setTitle("Magic Hound · " + selected.label());
        popup.show();
        var owner = run();
        long id = selected.sequence();
        owner.pin(id);
        inspectors.add(popup);
        popup.setOnHidden(
                e -> {
                    inspectors.remove(popup);
                    var removed = owner.release(id);
                    if (owner == run()) evict(removed);
                });
    }

    private void refresh() {
        stage.setTitle(
                (workspace.name == null ? "Magic Hound" : workspace.name + " · Magic Hound"));
        track.setText(run().tracking() ? "Pause tracking" : "Resume tracking");
        record.setText(run().recording() ? "Pause recording" : "Record");
        sample.setDisable(sourcing);
        for (var p : panels)
            p.switches(
                    run().preset,
                    run().recording()
                            && run().tags().stream()
                                    .anyMatch(
                                            t ->
                                                    DashboardPreset.includes(p.key, t)
                                                            && run().preset.recorded(t)));
        status();
    }

    private void status() {
        String mode =
                run().recording() ? "Recording" : run().tracking() ? "Tracking" : "Tracking paused";
        String size;
        try {
            size = String.format(Locale.ROOT, "%.2f MiB on disk", run().size() / 1048576.0);
        } catch (IOException ex) {
            size = "Log size unavailable";
        }
        state.setText(
                mode
                        + "    ·    "
                        + rows.size()
                        + " messages    ·    "
                        + size
                        + "    ·    "
                        + (workspace.name == null ? "Working session" : workspace.name)
                        + (run().notice.isEmpty() ? "" : "    ·    " + run().notice));
    }

    private void accept(InputChunk chunk) throws Exception {
        boolean writing = run().recording();
        var update = run().accept(chunk);
        evict(update.removed());
        var evicted = new HashSet<>(update.removed());
        var incoming =
                update.added().stream().filter(r -> !evicted.contains(r.sequence())).toList();
        rows.addAll(incoming);
        for (var r : incoming) if (displayed(r)) visible.add(r);
        if (!update.added().isEmpty()) {
            range();
            if (writing != run().recording()) refresh();
            else status();
        }
    }

    private void evict(List<Long> expired) {
        if (expired.isEmpty()) return;
        var removed = new HashSet<>(expired);
        rows.removeIf(r -> removed.contains(r.sequence()));
        rebuildVisible();
    }

    private void play() throws Exception {
        if (sourcing || !allowResume()) return;
        var chunks =
                SyntheticRun.create(
                                catalog,
                                "synthetic-" + UUID.randomUUID().toString().substring(0, 8),
                                Instant.now())
                        .iterator();
        sourcing = true;
        refresh();
        playback =
                new Timeline(
                        new KeyFrame(
                                Duration.millis(80),
                                e ->
                                        act(
                                                () -> {
                                                    try {
                                                        if (chunks.hasNext()) accept(chunks.next());
                                                        else finishSource();
                                                    } catch (Exception ex) {
                                                        finishSource();
                                                        throw ex;
                                                    }
                                                })));
        playback.setCycleCount(Animation.INDEFINITE);
        playback.play();
    }

    private boolean beginStream() throws Exception {
        if (sourcing) throw new IOException("An input source is active");
        return allowResume();
    }

    private void readStream(InputStream input) {
        startInput(sink -> ReadableStream.read(input, sink), input == System.in ? () -> {} : input);
    }

    private void packetSource(boolean live) throws Exception {
        if (!beginStream()) return;
        String adapter = null;
        Path file = null;
        if (live) {
            var adapters = WiresharkCapture.interfaces();
            if (adapters.isEmpty()) throw new IOException("TShark found no capture interfaces");
            var preferred =
                    adapters.stream()
                            .filter(s -> s.contains("Loopback"))
                            .findFirst()
                            .orElse(adapters.getFirst());
            var dialog = new ChoiceDialog<>(preferred, adapters);
            dialog.initOwner(stage);
            dialog.setHeaderText("Choose the interface carrying readable Gate traffic");
            var choice = dialog.showAndWait();
            if (choice.isEmpty()) return;
            adapter = choice.get().split("\\.", 2)[0].trim();
        } else {
            var chooser = new FileChooser();
            chooser.setTitle("Open readable TCP capture");
            chooser.getExtensionFilters()
                    .add(
                            new FileChooser.ExtensionFilter(
                                    "Packet captures", "*.pcapng", "*.pcap", "*.cap"));
            var choice = chooser.showOpenDialog(stage);
            if (choice == null) return;
            file = choice.toPath();
        }
        var prompt = new TextInputDialog();
        prompt.initOwner(stage);
        prompt.setHeaderText("Server TCP port for the readable stream");
        var answer = prompt.showAndWait();
        if (answer.isEmpty()) return;
        int port = Integer.parseInt(answer.get().strip());
        var capture =
                live ? WiresharkCapture.live(adapter, port, 0) : WiresharkCapture.file(file, port);
        startInput(capture::read, capture);
    }

    private void startInput(StreamInput.Producer source, Closeable close) {
        sourcing = true;
        refresh();
        streamInput =
                new StreamInput(
                        source,
                        close,
                        this::accept,
                        ex -> {
                            act(this::finishSource);
                            if (ex != null) error(ex);
                        });
    }

    private void finishSource() throws Exception {
        if (playback != null) playback.stop();
        if (streamInput != null) {
            streamInput.close();
            streamInput = null;
        }
        sourcing = false;
        refresh();
        run().finishInput();
    }

    private boolean allowResume() {
        if (!resumePrompt) return true;
        if (!confirm("Continue this saved research run?")) return false;
        resumePrompt = false;
        act(() -> run().tracking(true));
        return true;
    }

    private void replace(Path file) throws Exception {
        if (file != null) replace(file, false);
    }

    private void replace(Path file, boolean discard) throws Exception {
        if (sourcing) throw new IOException("Wait for the current input to finish");
        if ((discard || workspace.name != null || !rows.isEmpty())
                && !confirm("Replace the current working session? Saved copies stay available."))
            return;
        setupHistory.remember(run().preset);
        workspace.replace(file);
        setupHistory.remember(run().preset);
        resumePrompt = file != null;
        reload();
    }

    private void save(boolean as) throws IOException {
        Path dest = workspace.destination;
        if (as || dest == null)
            dest =
                    choose(
                            "Save session",
                            "*.mhs",
                            true,
                            (workspace.name == null ? "Gate run" : workspace.name)
                                            .replaceFirst("(?i)\\.mhs$", "")
                                    + ".mhs");
        if (dest != null) {
            workspace.save(dest);
            refresh();
        }
    }

    private Path choose(String title, String pattern, boolean save, String name) {
        var chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(pattern, pattern));
        if (name != null) chooser.setInitialFileName(name);
        var file = save ? chooser.showSaveDialog(stage) : chooser.showOpenDialog(stage);
        return file == null ? null : file.toPath();
    }

    private boolean confirm(String text) {
        var dialog =
                new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.OK, ButtonType.CANCEL);
        dialog.initOwner(stage);
        return dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    private MenuItem menu(String name, Action action) {
        var item = new MenuItem(name);
        item.setOnAction(e -> act(action));
        return item;
    }

    private void act(Action action) {
        try {
            action.run();
        } catch (Exception ex) {
            error(ex);
        }
    }

    private void error(Exception ex) {
        var alert =
                new Alert(
                        Alert.AlertType.ERROR,
                        Objects.toString(ex.getMessage(), ex.getClass().getSimpleName()));
        alert.initOwner(stage);
        alert.setHeaderText("Magic Hound");
        alert.showAndWait();
    }

    @Override
    public void stop() throws Exception {
        if (playback != null) playback.stop();
        if (streamInput != null) streamInput.close();
        if (workspace != null) workspace.close();
    }
}
