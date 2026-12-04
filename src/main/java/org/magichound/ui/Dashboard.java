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
    private Stage masterInspector;
    private MessageCatalog catalog;
    private Workspace workspace;
    private CatalogTree tree;
    private final ObservableList<MessageRow> rows = FXCollections.observableArrayList();
    private final List<MessagePanel> panels = new ArrayList<>();
    private final List<MessageRow> visible = new ArrayList<>();
    private final PanelGrid grid = new PanelGrid();
    private StreamInput streamInput;
    private GateKeyLog activeKeys;
    private final ContextPanel context = new ContextPanel();
    private final MmoContextPanel mmoContext = new MmoContextPanel();
    private final ConnectionPanel connection =
            new ConnectionPanel(
                    () -> act(this::chooseTarget),
                    () -> act(this::chooseInterface),
                    () -> act(this::restartMonitor));
    private GameMonitor monitor;
    private long watchGeneration;
    private SetupHistory setupHistory;
    private final Label state = new Label();
    private final Button record = new Button(), track = new Button();
    private final MenuItem sample = new MenuItem("Synthetic run");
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
    private boolean sourcing;
    private Timeline playback;
    private final java.util.Set<Stage> inspectors = new HashSet<>();

    String recordingId() {
        return run().recordingId();
    }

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
        showMasterInspector();
        if (workspace.targetExecutable != null) restartMonitor();
        if (getParameters() != null && !getParameters().getRaw().isEmpty()) {
            var requested = Path.of(getParameters().getRaw().getFirst());
            act(() -> replace(requested));
        }
    }

    private VBox toolbar() {
        var session = new MenuButton("Session");
        var recent = new Menu("Recents");
        var saveAs = menu("Save As…", this::saveAs);
        var closeSession =
                menu(
                        "Close Session",
                        () -> {
                            workspace.closeSession();
                            reload();
                        });
        session.getItems()
                .addAll(
                        menu("New Session…", this::newSession),
                        menu("Open…", () -> replace(choose("Open session", "*.mhs", false, null))),
                        recent,
                        new SeparatorMenuItem(),
                        saveAs,
                        closeSession);
        session.setOnShowing(
                e -> {
                    saveAs.setDisable(workspace.destination == null);
                    closeSession.setDisable(workspace.destination == null);
                    recent.getItems().clear();
                    for (Path path : workspace.recents) {
                        var item = menu(path.toString(), () -> replace(path));
                        item.setDisable(!Files.isRegularFile(path));
                        recent.getItems().add(item);
                    }
                    recent.setDisable(recent.getItems().isEmpty());
                });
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
        var source = new MenuButton("Diagnostic");
        source.getItems().add(sample);
        source.getItems()
                .addAll(
                        menu("Capture readable TCP…", () -> packetSource(true, null)),
                        menu("Open readable TCP capture…", () -> packetSource(false, null)),
                        menu(
                                "Capture protected TCP…",
                                () -> {
                                    var keys = promptKeylog();
                                    if (keys != null) packetSource(true, keys);
                                }),
                        menu(
                                "Open protected TCP capture…",
                                () -> {
                                    var keys = promptKeylog();
                                    if (keys != null) packetSource(false, keys);
                                }));
        source.getItems()
                .add(
                        menu(
                                "Read Gate stream…",
                                () -> {
                                    var path = choose("Read Gate stream", "*.ndjson", false, null);
                                    if (path != null && beginStream())
                                        readStream(Files.newInputStream(path), path.toString());
                                }));
        source.getItems()
                .addAll(
                        menu(
                                "Read standard input",
                                () -> {
                                    if (beginStream()) readStream(System.in, "Standard input");
                                }),
                        menu(
                                "Stop diagnostic input",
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
                                    if (workspace.destination == null) return;
                                    run().recording(!run().recording());
                                    scrub.pauses(run().pauses());
                                    refresh();
                                }));
        track.setOnAction(
                e ->
                        act(
                                () -> {
                                    run().tracking(!run().tracking());
                                    scrub.pauses(run().pauses());
                                    refresh();
                                }));
        sample.setOnAction(e -> act(this::play));
        var spring = new Region();
        HBox.setHgrow(spring, Priority.ALWAYS);
        var showInspector = new Button("Master Inspector");
        showInspector.setId("show-master-inspector");
        showInspector.setTooltip(
                new Tooltip("Show the inspector that follows the selected message"));
        showInspector.setOnAction(e -> showMasterInspector());
        var bar = new HBox(8, brand, session, source, preset, spring, showInspector, track, record);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("toolbar");
        return new VBox(bar, connection, context, mmoContext);
    }

    private Pane workArea() {
        grid.configure(() -> run().preset, () -> act(() -> workspace.persist()));
        var scroll = new ScrollPane(grid);
        grid.scrollHost(scroll);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        scroll.viewportBoundsProperty()
                .addListener(
                        (obs, old, bounds) -> {
                            grid.viewport(bounds.getWidth(), bounds.getHeight());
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
        return feeds;
    }

    private void reload() throws Exception {
        mmoContext.show(run().mmoContext());
        if (monitor == null)
            context.reset(
                    workspace.destination == null
                            ? "Waiting for Gate handshake"
                            : "Reviewing saved session");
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
                            });
            panels.add(panel);
            panel.table.addEventFilter(
                    ScrollEvent.SCROLL,
                    e -> {
                        if (e.getDeltaY() == 0) return;
                        stopFollow();
                        if (sync.isSelected()) Platform.runLater(() -> syncFrom(panel));
                    });
        }
        grid.arrange(panels);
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
        rows.removeIf(row -> !run().logVisible(row));
        visible.clear();
        for (var row : rows) if (displayed(row)) visible.add(row);
        range();
    }

    private boolean displayed(MessageRow row) {
        return run().logVisible(row)
                && run().preset.tracked(row)
                && panels.stream().anyMatch(p -> row.matches(p.key));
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

    /** Refilter all saved history, retaining any unrecorded live rows still in memory. */
    private void mergeRecordedHistory() throws Exception {
        var merged = new TreeMap<Long, MessageRow>();
        for (var row : rows) merged.put(row.sequence(), row);
        for (var row : run().recordedRows()) merged.put(row.sequence(), row);
        rows.setAll(merged.values().stream().filter(run()::logVisible).toList());
    }

    private void change(String key, boolean on, boolean recursive) {
        act(
                () -> {
                    var next = DashboardPreset.parse(run().preset.json());
                    next.select(key, on);
                    if (recursive)
                        for (String tag : run().tags())
                            if (DashboardPreset.includes(key, tag)) {
                                String path = "";
                                for (String part : DashboardPreset.groupKey(tag).split("::")) {
                                    path = path.isEmpty() ? part : path + "::" + part;
                                    if (DashboardPreset.includes(key, path)) next.select(path, on);
                                }
                            }
                    run().applyPreset(next);
                    workspace.persist();
                    mergeRecordedHistory();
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
        mergeRecordedHistory();
        workspace.persist();
        rebuildPanels();
        refresh();
    }

    private void inspect(MessageRow row) {
        act(
                () -> {
                    var current = run().inspect(row);
                    if (!sourcing && monitor == null && current.decoded() != null)
                        context.review(row.connection(), current.decoded().nextContext());
                    if (!sourcing && monitor == null) mmoContext.show(current.mmo());
                    run().pin(row.sequence());
                    if (selected != null) evict(run().release(selected.sequence()));
                    inspection = current;
                    selected = current.decoded() == null ? row : row.interpreted(current.decoded());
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

    private void showMasterInspector() {
        if (masterInspector == null) {
            masterInspector = new Stage();
            masterInspector.initOwner(stage);
            masterInspector.setTitle("Master Inspector");
            inspector.setPadding(new Insets(12));
            var scene = new Scene(inspector, 960, 640);
            scene.getStylesheets().addAll(stage.getScene().getStylesheets());
            masterInspector.setScene(scene);
            masterInspector.setMinWidth(640);
            masterInspector.setMinHeight(300);
            // Closing hides this reusable window. Selection keeps updating its retained view.
        }
        masterInspector.setIconified(false);
        masterInspector.show();
        masterInspector.toFront();
        masterInspector.requestFocus();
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
        track.setTooltip(
                new Tooltip(
                        "Pause or resume the live panels. Network monitoring and protocol context"
                                + " and recording continue."));
        record.setDisable(workspace.destination == null);
        record.setText(run().recording() ? "Pause recording" : "Record");
        record.setTooltip(
                new Tooltip(
                        workspace.destination == null
                                ? "Create or open a session file to record"
                                : "Record all traffic directly into the session file; changes save"
                                      + " continuously"));
        sample.setDisable(sourcing);
        for (var p : panels) p.switches(run().preset);
        rebuildVisible();
        status();
    }

    private void status() {
        String mode =
                run().recording()
                        ? "Recording all traffic"
                                + (run().tracking() ? "" : " · live panels paused")
                        : run().tracking()
                                ? "Live panels enabled"
                                : "Live panels paused · monitoring continues";
        String size;
        try {
            size =
                    String.format(
                            Locale.ROOT,
                            workspace.destination == null
                                    ? "%.2f MiB in memory"
                                    : "%.2f MiB on disk",
                            run().size() / 1048576.0);
        } catch (IOException ex) {
            size = "Log size unavailable";
        }
        state.setText(
                mode
                        + "    ·    "
                        + (workspace.destination == null
                                ? run().bufferedCount() + " buffered"
                                : run().recordedCount() + " saved")
                        + " · "
                        + visible.size()
                        + " displayed    ·    "
                        + size
                        + "    ·    "
                        + (workspace.name == null
                                ? "No session open"
                                : workspace.name + " · Recording ID " + run().recordingId())
                        + (run().notice.isEmpty() ? "" : "    ·    " + run().notice));
    }

    private void accept(InputChunk chunk) throws Exception {
        boolean writing = run().recording();
        var update = run().accept(chunk);
        context.readable(chunk.connection(), run().context(chunk.connection()));
        mmoContext.show(run().mmoContext());
        showUpdate(update, writing);
    }

    private void accept(RawTraffic traffic) throws Exception {
        boolean writing = run().recording();
        showUpdate(run().accept(traffic), writing);
        mmoContext.show(run().mmoContext());
    }

    private void showUpdate(CaptureSession.Update update, boolean writing) {
        evict(update.removed());
        var evicted = new HashSet<>(update.removed());
        var incoming =
                update.added().stream()
                        .filter(run()::logVisible)
                        .filter(r -> !evicted.contains(r.sequence()))
                        .toList();
        rows.addAll(incoming);
        for (var r : incoming) if (displayed(r)) visible.add(r);
        if (!update.added().isEmpty()) range();
        if (writing != run().recording()) refresh();
        else status();
    }

    private void evict(List<Long> expired) {
        if (expired.isEmpty()) return;
        var removed = new HashSet<>(expired);
        rows.removeIf(r -> removed.contains(r.sequence()));
        rebuildVisible();
    }

    private void play() throws Exception {
        if (sourcing) return;
        run().tracking(true);
        context.reset("Synthetic run");
        context.keySource("Not required");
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
        return true;
    }

    private void chooseTarget() throws Exception {
        var picker = new FileChooser();
        picker.setTitle("Select the actual game executable");
        picker.getExtensionFilters()
                .add(new FileChooser.ExtensionFilter("Windows executables", "*.exe"));
        if (workspace.targetExecutable != null
                && Files.isDirectory(workspace.targetExecutable.getParent()))
            picker.setInitialDirectory(workspace.targetExecutable.getParent().toFile());
        var choice = picker.showOpenDialog(stage);
        if (choice == null) return;
        workspace.targetExecutable = choice.toPath().toRealPath();
        workspace.persist();
        restartMonitor();
    }

    private void chooseInterface() throws Exception {
        var options = new ArrayList<String>();
        options.add("Automatic");
        options.addAll(WiresharkCapture.interfaces());
        var dialog = new ChoiceDialog<>("Automatic", options);
        dialog.initOwner(stage);
        dialog.setHeaderText("Network carrying the game traffic");
        dialog.setContentText("Automatic uses active interfaces and loopback.");
        var selected = dialog.showAndWait();
        if (selected.isEmpty()) return;
        String value = selected.get();
        workspace.captureInterfaceName =
                value.equals("Automatic")
                        ? value
                        : value.substring(value.indexOf(" (") + 2).replaceFirst("\\)$", "");
        // Persist the device name, not the adapter number (which can change).
        workspace.captureInterface =
                value.equals("Automatic")
                        ? value
                        : value.substring(value.indexOf(' ') + 1).split(" ", 2)[0];
        workspace.persist();
        restartMonitor();
    }

    private void restartMonitor() {
        stopWatcher();
        connection.target(workspace.targetExecutable, workspace.captureInterfaceName);
        context.reset("Waiting for Gate handshake");
        mmoContext.show(null);
        if (workspace.targetExecutable == null) return;
        long generation = watchGeneration;
        monitor =
                new GameMonitor(
                        workspace.targetExecutable,
                        workspace.captureInterface,
                        chunk -> {
                            var task =
                                    new FutureTask<Void>(
                                            () -> {
                                                if (generation == watchGeneration) accept(chunk);
                                                return null;
                                            });
                            Platform.runLater(task);
                            task.get();
                        },
                        new RawTraffic.Sink() {
                            public void accept(RawTraffic traffic) throws Exception {
                                onMonitorThread(generation, () -> Dashboard.this.accept(traffic));
                            }

                            public void context(TrafficContext value) throws Exception {
                                onMonitorThread(
                                        generation,
                                        () -> {
                                            showUpdate(run().connection(value), run().recording());
                                            mmoContext.show(run().mmoContext());
                                        });
                            }
                        },
                        snapshot ->
                                Platform.runLater(
                                        () -> {
                                            if (generation == watchGeneration)
                                                connection.observed(snapshot);
                                        }),
                        text ->
                                Platform.runLater(
                                        () -> {
                                            if (generation == watchGeneration)
                                                connection.status(text);
                                        }),
                        status ->
                                Platform.runLater(
                                        () -> {
                                            if (generation == watchGeneration) {
                                                context.detected(status);
                                                context.readable(
                                                        status.connection(),
                                                        run().context(status.connection()));
                                            }
                                        }));
    }

    private void onMonitorThread(long generation, Action action) throws Exception {
        var task =
                new FutureTask<Void>(
                        () -> {
                            if (generation == watchGeneration) action.run();
                            return null;
                        });
        Platform.runLater(task);
        task.get();
    }

    private void stopWatcher() {
        watchGeneration++;
        if (monitor != null) {
            monitor.close();
            monitor = null;
        }
    }

    private void readStream(InputStream input, String label) {
        context.reset(label);
        context.keySource("Not required");
        startInput(sink -> ReadableStream.read(input, sink), input == System.in ? () -> {} : input);
    }

    private GateKeyLog promptKeylog() throws Exception {
        if (sourcing) throw new IOException("An input source is active");
        var chooser = new FileChooser();
        chooser.setTitle("Gate keylog from the patched client (optional)");
        chooser.getExtensionFilters()
                .add(new FileChooser.ExtensionFilter("Keylog", "*.ndjson", "*.json", "*.log"));
        var chosen = chooser.showOpenDialog(stage);
        Path file = chosen == null ? null : chosen.toPath();
        var prompt = new TextInputDialog();
        prompt.initOwner(stage);
        prompt.setHeaderText("UDP port to receive live keys (optional)");
        var answer = prompt.showAndWait();
        Integer port = null;
        if (answer.isPresent() && !answer.get().isBlank())
            port = Integer.parseInt(answer.get().strip());
        if (file == null && port == null) {
            throw new IOException(
                    "Choose a keylog file or a UDP port to decrypt protected traffic");
        }
        return GateKeyLog.open(file, port);
    }

    private void packetSource(boolean live, GateKeyLog keys) throws Exception {
        if (!beginStream()) {
            if (keys != null) keys.close();
            return;
        }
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
            if (choice.isEmpty()) {
                if (keys != null) keys.close();
                return;
            }
            adapter = choice.get().split("\\.", 2)[0].trim();
        } else {
            var chooser = new FileChooser();
            chooser.setTitle("Open readable TCP capture");
            chooser.getExtensionFilters()
                    .add(
                            new FileChooser.ExtensionFilter(
                                    "Packet captures", "*.pcapng", "*.pcap", "*.cap"));
            var choice = chooser.showOpenDialog(stage);
            if (choice == null) {
                if (keys != null) keys.close();
                return;
            }
            file = choice.toPath();
        }
        var prompt = new TextInputDialog();
        prompt.initOwner(stage);
        prompt.setHeaderText("Server TCP port for the readable stream");
        var answer = prompt.showAndWait();
        if (answer.isEmpty()) {
            if (keys != null) keys.close();
            return;
        }
        int port = Integer.parseInt(answer.get().strip());
        var capture =
                live ? WiresharkCapture.live(adapter, port, 0) : WiresharkCapture.file(file, port);
        context.reset(live ? "TCP adapter " + adapter : file.getFileName().toString());
        if (keys == null) {
            startInput(capture::read, capture);
        } else {
            activeKeys = keys;
            context.keySource(keys.summary());
            startInput(
                    sink -> capture.read(sink, keys),
                    () -> {
                        try {
                            capture.close();
                        } finally {
                            keys.close();
                        }
                    });
        }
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
        activeKeys = null;
        sourcing = false;
        refresh();
        if (monitor == null) run().finishInput();
    }

    private void newSession() throws Exception {
        var file = choose("New Session", "*.mhs", true, "Session.mhs");
        if (file == null) return;
        boolean include = true;
        if (workspace.destination == null && run().bufferedCount() > 0) {
            var save = new ButtonType("Save buffered traffic", ButtonBar.ButtonData.YES);
            var discard = new ButtonType("Discard buffered traffic", ButtonBar.ButtonData.NO);
            var dialog =
                    new Alert(
                            Alert.AlertType.CONFIRMATION,
                            "Include the "
                                    + run().bufferedCount()
                                    + " retained records from tracking without a session?",
                            save,
                            discard,
                            ButtonType.CANCEL);
            dialog.initOwner(stage);
            dialog.setHeaderText("Create session from live traffic");
            ((Button) dialog.getDialogPane().lookupButton(save)).setDefaultButton(true);
            var choice = dialog.showAndWait().orElse(ButtonType.CANCEL);
            if (choice == ButtonType.CANCEL) return;
            include = choice == save;
        }
        setupHistory.remember(run().preset);
        workspace.create(file, include);
        reload();
    }

    private void replace(Path file) throws Exception {
        if (file == null) return;
        if (workspace.destination == null
                && run().bufferedCount() > 0
                && !confirm(
                        "Opening a session discards the current in-memory traffic. Create a New"
                            + " Session first to retain it. Continue?"))
            return;
        if (!SessionStore.nativeFile(file)) {
            var target =
                    choose(
                            "Create editable copy of legacy session",
                            "*.mhs",
                            true,
                            file.getFileName().toString().replaceFirst("(?i)\\.mhs$", "")
                                    + " editable.mhs");
            if (target == null) return;
            // The destination is explicit; the old ZIP archive is never overwritten or extracted to
            // a hidden database.
            var imported = SessionStore.open(file, target);
            imported.store().close();
            file = target;
        }
        if (sourcing) finishSource();
        setupHistory.remember(run().preset);
        workspace.replace(file);
        setupHistory.remember(run().preset);
        reload();
    }

    private void saveAs() throws IOException {
        if (workspace.destination == null) return;
        var file =
                choose(
                        "Save Session As",
                        "*.mhs",
                        true,
                        workspace.name.replaceFirst("(?i)\\.mhs$", "") + " copy.mhs");
        if (file != null) {
            workspace.save(file);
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
        grid.finishMove();
        stopWatcher();
        if (playback != null) playback.stop();
        if (streamInput != null) streamInput.close();
        if (masterInspector != null) masterInspector.close();
        for (var popup : List.copyOf(inspectors)) popup.close();
        if (workspace != null) workspace.close();
    }
}
