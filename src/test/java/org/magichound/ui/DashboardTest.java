package org.magichound.ui;

import static org.junit.jupiter.api.Assertions.*;

import javafx.application.Platform;
import javafx.scene.control.*;
import javafx.stage.Stage;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.concurrent.*;

/** Exercise the same JavaFX scene and synthetic source used by the desktop entry point. */
class DashboardTest {
    @TempDir Path dir;

    private <T> T fx(Callable<T> task) throws Exception {
        var pending = new FutureTask<>(task);
        Platform.runLater(pending);
        return pending.get(20, TimeUnit.SECONDS);
    }

    @Test
    void multiPanelRunAndInspector() throws Exception {
        var catalog = new org.magichound.catalog.MessageCatalog();
        var bundle = dir.resolve("research.mhs");
        try (var workspace = new Workspace(dir, catalog)) {
            workspace.create(bundle, false);
            workspace.run.recording(true);
            workspace.run.accept(
                    new org.magichound.input.RawTraffic(
                            new org.magichound.input.TrafficContext(
                                    "unknown-udp",
                                    "UDP",
                                    "127.0.0.1:123",
                                    "127.0.0.1:456",
                                    42,
                                    "game.exe",
                                    "Unknown",
                                    null,
                                    null),
                            org.magichound.gate.Direction.S2C,
                            java.time.Instant.EPOCH,
                            new byte[] {0, -1, 42},
                            0,
                            0,
                            0,
                            "loopback"));
            workspace.save(bundle);
        }
        System.setProperty("magichound.workspace", dir.toString());
        var ready = new CountDownLatch(1);
        Platform.startup(ready::countDown);
        assertTrue(ready.await(10, TimeUnit.SECONDS));
        Platform.setImplicitExit(false);
        var dashboard = fx(Dashboard::new);
        var stage =
                fx(
                        () -> {
                            var window = new Stage();
                            dashboard.start(window);
                            assertTrue(
                                    ((Button) window.getScene().lookup(".primary")).isDisabled());
                            var open = Dashboard.class.getDeclaredMethod("replace", Path.class);
                            open.setAccessible(true);
                            open.invoke(dashboard, bundle);
                            assertFalse(
                                    ((Button) window.getScene().lookup(".primary")).isDisabled());
                            ((Button) window.getScene().lookup(".primary")).fire();
                            assertEquals(
                                    2,
                                    window.getScene().getRoot().lookupAll(".traffic-panel").size());
                            assertNotNull(window.getScene().lookup("#connection-executable"));
                            assertNotNull(window.getScene().lookup("#mmo-route"));
                            var mmoPanel = new MmoContextPanel();
                            mmoPanel.show(
                                    new org.magichound.gate.MmoContext(
                                            "gate",
                                            java.util.Map.of(),
                                            true,
                                            "sync_space_info.use_gate_conn",
                                            java.util.Map.of(),
                                            "Not observed",
                                            java.util.Map.of()));
                            assertEquals("Gate", ((Label) mmoPanel.lookup("#mmo-route")).getText());
                            var groups =
                                    ((TreeView<?>) window.getScene().lookup(".tree-view"))
                                            .getRoot()
                                            .getChildren();
                            assertEquals(
                                    java.util.Set.of("Gate", "MMO", "Direct", "TCP", "UDP"),
                                    groups.stream()
                                            .map(n -> n.getValue().toString())
                                            .collect(java.util.stream.Collectors.toSet()));
                            window.getScene().getRoot().lookupAll(".menu-button").stream()
                                    .map(n -> (MenuButton) n)
                                    .filter(b -> b.getText().equals("Diagnostic"))
                                    .findFirst()
                                    .orElseThrow()
                                    .getItems()
                                    .stream()
                                    .filter(item -> item.getText().equals("Synthetic run"))
                                    .findFirst()
                                    .orElseThrow()
                                    .fire();
                            return window;
                        });
        try {
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
            while (System.nanoTime() < limit
                    && !fx(
                            () ->
                                    stage.getScene().getRoot().lookupAll(".table-view").stream()
                                            .anyMatch(
                                                    n ->
                                                            ((TableView<?>) n).getItems().size()
                                                                    >= 20))) Thread.sleep(100);
            fx(
                    () -> {
                        var root = stage.getScene().getRoot();
                        var table =
                                root.lookupAll(".table-view").stream()
                                        .map(n -> (TableView<?>) n)
                                        .max(
                                                java.util.Comparator.comparingInt(
                                                        t -> t.getItems().size()))
                                        .orElseThrow();
                        assertEquals(20, table.getItems().size());
                        assertEquals(
                                java.util.List.of("", "Message", "Summary"),
                                table.getColumns().stream().map(TableColumn::getText).toList());
                        assertTrue(
                                root.lookupAll(".check-box").stream()
                                        .map(n -> (CheckBox) n)
                                        .noneMatch(c -> "Record".equals(c.getText())));
                        var allPanel =
                                (MessagePanel)
                                        root.lookupAll(".traffic-panel").stream()
                                                .filter(n -> ((MessagePanel) n).key.isEmpty())
                                                .findFirst()
                                                .orElseThrow();
                        toggleGroups(dashboard, false);
                        assertEquals(0, table.getItems().size());
                        toggleGroups(dashboard, true);
                        assertEquals(20, table.getItems().size());
                        assertEquals(
                                "Synthetic run",
                                ((Label) root.lookup("#context-status")).getText());
                        assertTrue(
                                ((Label) root.lookup("#context-salts"))
                                        .getText()
                                        .contains("S→C 7"));
                        assertTrue(
                                ((Label) root.lookup("#context-connection"))
                                        .getText()
                                        .startsWith("synthetic-"));
                        var recordingId = dashboard.recordingId();
                        java.util.UUID.fromString(recordingId);
                        table.getSelectionModel().select(0);
                        assertTrue(
                                ((TextArea) masterInspector().getScene().lookup(".inspector-text"))
                                        .getText()
                                        .contains("00 ff 2a"));
                        table.getSelectionModel().select(16);
                        assertTrue(
                                ((TextArea) masterInspector().getScene().lookup(".inspector-text"))
                                        .getText()
                                        .contains("update_item"));
                        var sessionMenu =
                                root.lookupAll(".menu-button").stream()
                                        .map(n -> (MenuButton) n)
                                        .filter(b -> "Session".equals(b.getText()))
                                        .findFirst()
                                        .orElseThrow();
                        assertTrue(
                                sessionMenu.getItems().stream()
                                        .noneMatch(item -> "Save".equals(item.getText())));
                        assertTrue(
                                sessionMenu.getItems().stream()
                                        .anyMatch(item -> "New Session…".equals(item.getText())));
                        assertTrue(
                                sessionMenu.getItems().stream()
                                        .anyMatch(item -> "Close Session".equals(item.getText())));
                        var saved =
                                org.magichound.session.SessionStore.open(
                                        bundle, dir.resolve("review.sqlite"));
                        try (var log = saved.store()) {
                            var reviewed =
                                    new org.magichound.session.CaptureSession(
                                            catalog, log, saved.preset());
                            assertEquals(recordingId, reviewed.recordingId());
                            assertEquals(20, log.rows().size());
                            assertEquals(2821, log.rows().get(16).catalogId());
                        }
                        return null;
                    });
            var rendered = new CountDownLatch(1);
            fx(
                    () -> {
                        new javafx.animation.AnimationTimer() {
                            private int pulses;

                            @Override
                            public void handle(long now) {
                                if (++pulses == 3) {
                                    stop();
                                    rendered.countDown();
                                }
                            }
                        }.start();
                        return null;
                    });
            assertTrue(rendered.await(5, TimeUnit.SECONDS));
            fx(
                    () -> {
                        var text =
                                (TextArea) masterInspector().getScene().lookup(".inspector-text");
                        var skin = (javafx.scene.control.skin.TextAreaSkin) text.getSkin();
                        double argumentTop =
                                skin.getCharacterBounds(text.getText().indexOf("item_id = 42"))
                                        .getMinY();
                        assertTrue(
                                argumentTop >= 0 && argumentTop < text.getHeight(),
                                "Decoded arguments should be visible after row selection: "
                                        + argumentTop);
                        String snapshot = System.getProperty("magichound.snapshot");
                        if (snapshot != null) {
                            // Populate the evidence row to check wrapping with real-length
                            // identifiers.
                            var mmo =
                                    (MmoContextPanel)
                                            stage.getScene()
                                                    .lookup("#mmo-route")
                                                    .getParent()
                                                    .getParent();
                            var direct =
                                    new java.util.HashMap<String, com.google.gson.JsonElement>();
                            direct.put("ip", new com.google.gson.JsonPrimitive("192.0.2.8"));
                            direct.put("port", new com.google.gson.JsonPrimitive(5000));
                            direct.put("fec_port", new com.google.gson.JsonPrimitive(5001));
                            direct.put("use_tcp_direct", new com.google.gson.JsonPrimitive(false));
                            direct.put(
                                    "server_entity_id",
                                    new com.google.gson.JsonPrimitive("0123456789abcdef01234567"));
                            direct.put(
                                    "instance_id",
                                    new com.google.gson.JsonPrimitive("76543210fedcba9876543210"));
                            mmo.show(
                                    new org.magichound.gate.MmoContext(
                                            "gate",
                                            java.util.Map.of(
                                                    "area_type",
                                                            new com.google.gson.JsonPrimitive(113),
                                                    "area_oid",
                                                            new com.google.gson.JsonPrimitive(
                                                                    "76543210fedcba9876543210")),
                                            false,
                                            "sync_space_info.use_gate_conn",
                                            direct,
                                            "Bind requested; success unobserved",
                                            java.util.Map.of(
                                                    "udp-test",
                                                    "192.0.2.8:5001 · KCP/UDP FEC port")));
                            var img = stage.getScene().snapshot(null);
                            var pixels =
                                    new java.awt.image.BufferedImage(
                                            (int) img.getWidth(),
                                            (int) img.getHeight(),
                                            java.awt.image.BufferedImage.TYPE_INT_ARGB);
                            for (int y = 0; y < pixels.getHeight(); y++)
                                for (int x = 0; x < pixels.getWidth(); x++)
                                    pixels.setRGB(x, y, img.getPixelReader().getArgb(x, y));
                            javax.imageio.ImageIO.write(pixels, "png", Path.of(snapshot).toFile());
                        }
                        return null;
                    });
            fx(
                    () -> {
                        verifyAssembledRows(dashboard, stage);
                        verifyGateRows(dashboard, stage);
                        verifyCompactPanels();
                        verifyMasterInspector(stage);
                        return null;
                    });
        } finally {
            fx(
                    () -> {
                        stage.close();
                        dashboard.stop();
                        return null;
                    });
            Platform.exit();
            System.clearProperty("magichound.workspace");
        }
    }

    private void verifyAssembledRows(Dashboard dashboard, Stage stage) throws Exception {
        var panel =
                (MessagePanel)
                        stage.getScene().getRoot().lookupAll(".traffic-panel").stream()
                                .filter(node -> ((MessagePanel) node).key.isEmpty())
                                .findFirst()
                                .orElseThrow();
        int before = panel.table.getItems().size();
        byte[] body;
        try (var packer = org.msgpack.core.MessagePack.newDefaultBufferPacker()) {
            packer.packArrayHeader(7)
                    .packInt(1)
                    .packInt(0)
                    .packString("")
                    .packInt(0)
                    .packString("request_seed")
                    .packArrayHeader(0)
                    .packInt(1);
            body = packer.toByteArray();
        }
        byte[] frame =
                java.nio.ByteBuffer.allocate(4 + body.length)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .putInt(body.length)
                        .put(body)
                        .array();
        var accept =
                Dashboard.class.getDeclaredMethod("accept", org.magichound.input.RawTraffic.class);
        accept.setAccessible(true);
        var context =
                new org.magichound.input.TrafficContext(
                        "ui-direct",
                        "UDP",
                        "192.0.2.1:1000",
                        "192.0.2.2:7000",
                        42,
                        "game.exe",
                        "Unknown",
                        null,
                        null);
        for (int i = 0; i < 5; i++) {
            byte[] part =
                    java.util.Arrays.copyOfRange(
                            frame, frame.length * i / 5, frame.length * (i + 1) / 5);
            byte[] packet =
                    java.nio.ByteBuffer.allocate(24 + part.length)
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            .putInt(0x5c)
                            .put((byte) 0x51)
                            .put((byte) (4 - i))
                            .putShort((short) 0)
                            .putInt(0)
                            .putInt(i)
                            .putInt(0)
                            .putInt(part.length)
                            .put(part)
                            .array();
            accept.invoke(
                    dashboard,
                    new org.magichound.input.RawTraffic(
                            context,
                            org.magichound.gate.Direction.C2S,
                            java.time.Instant.EPOCH,
                            packet,
                            0,
                            0,
                            0,
                            "inspector-test"));
            assertEquals(before + (i == 4 ? 1 : i + 1), panel.table.getItems().size());
        }
        byte[] ack =
                java.nio.ByteBuffer.allocate(24)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        .putInt(0x5c)
                        .put((byte) 0x56)
                        .put((byte) 0)
                        .putShort((short) 0)
                        .putInt(0)
                        .putInt(4)
                        .putInt(0)
                        .putInt(1234)
                        .array();
        accept.invoke(
                dashboard,
                new org.magichound.input.RawTraffic(
                        context,
                        org.magichound.gate.Direction.S2C,
                        java.time.Instant.EPOCH,
                        ack,
                        0,
                        0,
                        0,
                        "ack-test"));
        assertEquals(before + 1, panel.table.getItems().size());
        panel.table.getSelectionModel().selectLast();
        var button = (Button) masterInspector().getScene().lookup("#transport-packets");
        assertFalse(button.isDisabled());
        button.fire();
        var browser =
                (Stage)
                        javafx.stage.Window.getWindows().stream()
                                .filter(
                                        window ->
                                                window instanceof Stage x
                                                        && x.getTitle().equals("Raw transport"))
                                .findFirst()
                                .orElseThrow();
        var rawTable = (TableView<?>) browser.getScene().lookup("#transport-packet-table");
        assertEquals(6, rawTable.getItems().size());
        rawTable.getSelectionModel().selectLast();
        assertTrue(
                ((TextArea) browser.getScene().lookup("#transport-packet-bytes"))
                        .getText()
                        .contains("ack-test"));
        browser.close();
        var text = (TextArea) masterInspector().getScene().lookup(".inspector-text");
        assertTrue(text.getText().contains("Source datagrams"));
        assertTrue(text.getText().contains("inspector-test"));
        assertTrue(text.getText().contains("5c 00 00 00 51 04"));
        toggleGroups(dashboard, false);
        assertEquals(0, panel.table.getItems().size());
        toggleGroups(dashboard, true);
        assertEquals(before + 1, panel.table.getItems().size());
    }

    private void verifyGateRows(Dashboard dashboard, Stage stage) throws Exception {
        var panel =
                (MessagePanel)
                        stage.getScene().getRoot().lookupAll(".traffic-panel").stream()
                                .filter(node -> ((MessagePanel) node).key.isEmpty())
                                .findFirst()
                                .orElseThrow();
        int before = panel.table.getItems().size();
        var raw =
                Dashboard.class.getDeclaredMethod("accept", org.magichound.input.RawTraffic.class);
        raw.setAccessible(true);
        var readable =
                Dashboard.class.getDeclaredMethod("accept", org.magichound.input.InputChunk.class);
        readable.setAccessible(true);
        var c =
                new org.magichound.input.TrafficContext(
                        "ui-gate",
                        "TCP",
                        "192.0.2.1:1000",
                        "192.0.2.2:7000",
                        42,
                        "game.exe",
                        "Gate",
                        1234L,
                        null);
        var out = org.magichound.gate.Direction.C2S;
        var in = org.magichound.gate.Direction.S2C;
        var time = java.time.Instant.EPOCH;
        byte[] request = {2, 0, 0, 0, 0, 0}, reply = {5, 0, 0, 0, 0, 0, 8, (byte) 0xd2, 9};
        raw.invoke(
                dashboard,
                new org.magichound.input.RawTraffic(
                        c, out, time, new byte[0], 100, 0, 2, "gate-test"));
        raw.invoke(
                dashboard,
                new org.magichound.input.RawTraffic(
                        c, in, time, new byte[0], 200, 0, 18, "gate-test"));
        raw.invoke(
                dashboard,
                new org.magichound.input.RawTraffic(
                        c, out, time, request, 101, 0, 24, "gate-test"));
        raw.invoke(
                dashboard,
                new org.magichound.input.RawTraffic(c, in, time, reply, 201, 0, 24, "gate-test"));
        assertEquals(before + 4, panel.table.getItems().size());
        readable.invoke(
                dashboard, new org.magichound.input.InputChunk(c.connection(), out, time, request));
        readable.invoke(
                dashboard, new org.magichound.input.InputChunk(c.connection(), in, time, reply));
        assertEquals(before + 2, panel.table.getItems().size());
        panel.table.getSelectionModel().selectLast();
        var button = (Button) masterInspector().getScene().lookup("#transport-packets");
        assertFalse(button.isDisabled());
        button.fire();
        var browser =
                (Stage)
                        javafx.stage.Window.getWindows().stream()
                                .filter(
                                        w ->
                                                w instanceof Stage x
                                                        && x.getTitle().equals("Raw transport"))
                                .findFirst()
                                .orElseThrow();
        var table = (TableView<?>) browser.getScene().lookup("#transport-packet-table");
        assertEquals(4, table.getItems().size());
        table.getSelectionModel().selectLast();
        String text = ((TextArea) browser.getScene().lookup("#transport-packet-bytes")).getText();
        assertTrue(text.contains("gate-test"));
        assertTrue(text.contains("05 00 00 00 00 00 08 d2 09"));
        browser.close();
        raw.invoke(
                dashboard,
                new org.magichound.input.RawTraffic(
                        c, out, time, new byte[] {1}, 107, 0, 24, "gate-partial"));
        assertEquals(before + 3, panel.table.getItems().size());
        toggleGroups(dashboard, false);
        toggleGroups(dashboard, true);
        assertEquals(before + 3, panel.table.getItems().size());
    }

    private void toggleGroups(Dashboard dashboard, boolean enabled) throws Exception {
        var change =
                Dashboard.class.getDeclaredMethod(
                        "change", String.class, boolean.class, boolean.class);
        change.setAccessible(true);
        for (String group : java.util.List.of("Gate", "MMO", "Direct", "TCP", "UDP"))
            change.invoke(dashboard, group, enabled, true);
    }

    private void verifyCompactPanels() throws Exception {
        var preset = new org.magichound.session.DashboardPreset();
        var rows =
                javafx.collections.FXCollections
                        .<org.magichound.session.MessageRow>observableArrayList();
        var first =
                new org.magichound.session.MessageRow(
                        1,
                        java.time.Instant.parse("2026-12-04T12:00:01Z"),
                        "test",
                        org.magichound.gate.Direction.S2C,
                        null,
                        "Gate",
                        "Incoming",
                        "First",
                        false,
                        false);
        var last =
                new org.magichound.session.MessageRow(
                        2,
                        first.time().plusSeconds(1),
                        "test",
                        org.magichound.gate.Direction.C2S,
                        null,
                        "Gate",
                        "Outgoing",
                        "Second",
                        false,
                        false);
        rows.addAll(first, last);
        var views = new java.util.ArrayList<MessagePanel>();
        for (String key : java.util.List.of("", "Gate", "TCP", "UDP"))
            views.add(new MessagePanel(key, rows, row -> {}, row -> {}, () -> {}));
        var panel = views.getFirst();
        assertTrue(panel.timestamp.getTooltip().getText().contains(last.time().toString()));
        panel.table.getSelectionModel().select(first);
        assertTrue(panel.timestamp.getTooltip().getText().contains(first.time().toString()));
        rows.add(
                new org.magichound.session.MessageRow(
                        3,
                        last.time().plusSeconds(1),
                        "test",
                        org.magichound.gate.Direction.S2C,
                        null,
                        "Gate",
                        "Third",
                        "Third",
                        false,
                        false));
        assertTrue(panel.timestamp.getTooltip().getText().contains(first.time().toString()));
        panel.table.getSelectionModel().clearSelection();
        assertTrue(
                panel.timestamp.getTooltip().getText().contains(rows.getLast().time().toString()));
        var grid = new PanelGrid();
        grid.configure(() -> preset, () -> {});
        grid.viewport(800, 500);
        grid.arrange(views);
        var scene = new javafx.scene.Scene(grid, 800, 500);
        scene.getStylesheets().add(getClass().getResource("/dashboard.css").toExternalForm());
        grid.resize(800, 500);
        grid.applyCss();
        grid.layout();
        assertEquals(2, grid.columns.getItems().size());
        assertTrue(panel.lookupAll(".check-box").isEmpty());
        assertEquals(
                java.util.List.of("", "Message", "Summary"),
                panel.table.getColumns().stream().map(TableColumn::getText).toList());
        var arrows =
                panel.table.lookupAll(".flow-cell").stream()
                        .map(n -> (TableCell<?, ?>) n)
                        .filter(c -> !c.isEmpty())
                        .toList();
        assertTrue(
                arrows.stream()
                        .anyMatch(c -> c.getTooltip().getText().equals("Incoming: server → game")));
        assertTrue(
                arrows.stream()
                        .anyMatch(c -> c.getTooltip().getText().equals("Outgoing: game → server")));
        double before = panel.getHeight(),
                neighbor = views.get(2).getHeight(),
                other = views.get(1).getHeight();
        assertFalse(grid.overflowing());
        grid.beginResize(panel);
        grid.resizeBy(37.25);
        grid.endResize();
        grid.layout();
        assertEquals(before + 37.25, panel.getHeight(), .01);
        assertEquals(neighbor - 37.25, views.get(2).getHeight(), .01);
        assertEquals(other, views.get(1).getHeight(), .01);
        grid.viewport(800, 220);
        grid.resize(800, grid.minHeight(800));
        grid.layout();
        assertTrue(grid.overflowing());
        grid.viewport(714, 220); // scrollbar near a two-column width threshold
        assertEquals(2, grid.columns.getItems().size());
        grid.viewport(800, 220);
        before = panel.getHeight();
        neighbor = views.get(2).getHeight();
        double belowY = views.get(2).getLayoutY();
        grid.beginResize(panel);
        grid.resizeBy(33.5);
        grid.endResize();
        grid.resize(800, grid.minHeight(800));
        grid.layout();
        assertEquals(before + 33.5, panel.getHeight(), .01);
        assertEquals(neighbor, views.get(2).getHeight(), .01);
        assertEquals(belowY + 33.5, views.get(2).getLayoutY(), .01);
        grid.columns.setDividerPositions(.35);
        grid.columns.layout();
        assertEquals(panel.getWidth(), views.get(2).getWidth(), .01);
        assertEquals(views.get(1).getWidth(), views.get(3).getWidth(), .01);
        assertTrue(panel.getWidth() < views.get(1).getWidth());
        grid.saveColumns();
        var restored = org.magichound.session.DashboardPreset.parse(preset.json());
        assertEquals(preset.panelHeights, restored.panelHeights);
        assertEquals(preset.columnDividers, restored.columnDividers);
        panel.table.getSelectionModel().select(first);
        double keptHeight = views.get(2).getHeight();
        assertTrue(grid.moveView("", 1, 1));
        grid.resize(800, grid.minHeight(800));
        grid.layout();
        assertEquals(
                java.util.List.of(java.util.List.of("TCP"), java.util.List.of("Gate", "", "UDP")),
                preset.panelLayout.get(2));
        assertSame(views.get(1).getParent(), panel.getParent());
        assertNotSame(views.get(2).getParent(), panel.getParent());
        assertSame(first, panel.table.getSelectionModel().getSelectedItem());
        assertEquals(keptHeight, views.get(2).getHeight(), .01);
        assertEquals(panel.getWidth(), views.get(1).getWidth(), .01);
        assertTrue(grid.moveView("", 1, 3)); // downward insertion accounts for source removal
        assertEquals(java.util.List.of("Gate", "UDP", ""), preset.panelLayout.get(2).get(1));
        assertTrue(grid.moveView("", 1, 0));
        assertEquals(java.util.List.of("", "Gate", "UDP"), preset.panelLayout.get(2).get(1));
        String unchanged = preset.json();
        assertFalse(grid.moveView("", 1, 0));
        assertEquals(unchanged, preset.json());
        assertFalse(grid.moveView("missing", 1, 0));
        assertTrue(grid.moveView("TCP", 1, 4));
        grid.resize(800, grid.minHeight(800));
        grid.layout();
        assertTrue(
                preset.panelLayout.get(2).get(0).isEmpty(),
                "An empty column remains a drop target");
        assertTrue(grid.moveView("Gate", 0, 0));
        var layout = org.magichound.session.DashboardPreset.parse(preset.json());
        assertEquals(preset.panelLayout, layout.panelLayout);
        grid.configure(() -> layout, () -> {});
        grid.arrange(views);
        grid.layout();
        assertSame(grid.columns.getItems().get(0), views.get(1).getParent());
        assertSame(grid.columns.getItems().get(1), panel.getParent());
        grid.viewport(380, 220);
        grid.resize(380, grid.minHeight(380));
        grid.layout();
        assertEquals(1, grid.columns.getItems().size());
        grid.viewport(800, 220);
        grid.resize(800, grid.minHeight(800));
        grid.layout();
        assertSame(grid.columns.getItems().get(0), views.get(1).getParent());
        assertSame(grid.columns.getItems().get(1), panel.getParent());
        var withoutUdp = new java.util.ArrayList<>(views);
        withoutUdp.remove(3);
        grid.arrange(withoutUdp);
        grid.layout();
        assertEquals(
                3,
                grid.lookupAll(".traffic-panel").size(),
                "Removed saved entries do not resurrect views");
        grid.arrange(views);
        grid.layout();
        assertEquals(4, grid.lookupAll(".traffic-panel").size());
    }

    private Stage masterInspector() {
        return (Stage)
                javafx.stage.Window.getWindows().stream()
                        .filter(
                                w ->
                                        w instanceof Stage s
                                                && s.getTitle().equals("Master Inspector"))
                        .findFirst()
                        .orElseThrow();
    }

    private void verifyMasterInspector(Stage main) {
        assertNull(
                main.getScene().lookup(".inspector-text"), "Main field has no embedded inspector");
        var master = masterInspector();
        assertEquals(main, master.getOwner());
        var show = (Button) main.getScene().lookup("#show-master-inspector");
        assertNotNull(show);
        var table =
                main.getScene().getRoot().lookupAll(".traffic-panel").stream()
                        .map(n -> (MessagePanel) n)
                        .filter(p -> p.key.isEmpty())
                        .findFirst()
                        .orElseThrow()
                        .table;
        table.getSelectionModel().select(0);
        String first = ((TextArea) master.getScene().lookup(".inspector-text")).getText();
        master.close();
        assertFalse(master.isShowing());
        table.getSelectionModel().select(1);
        assertFalse(
                master.isShowing(),
                "Selecting rows should not reopen a deliberately closed window");
        String second = ((TextArea) master.getScene().lookup(".inspector-text")).getText();
        assertNotEquals(first, second, "Hidden master continues following the selection");
        show.fire();
        assertSame(master, masterInspector());
        assertEquals(second, ((TextArea) master.getScene().lookup(".inspector-text")).getText());
        show.fire();
        assertEquals(
                1,
                javafx.stage.Window.getWindows().stream()
                        .filter(
                                w ->
                                        w instanceof Stage s
                                                && s.getTitle().equals("Master Inspector"))
                        .count());
        // A real double-click on a rendered row still opens a frozen comparison window.
        main.getScene().getRoot().applyCss();
        main.getScene().getRoot().layout();
        var row =
                table.lookupAll(".table-row-cell").stream()
                        .map(n -> (TableRow<?>) n)
                        .filter(r -> !r.isEmpty())
                        .findFirst()
                        .orElseThrow();
        var before = java.util.Set.copyOf(javafx.stage.Window.getWindows());
        row.fireEvent(
                new javafx.scene.input.MouseEvent(
                        javafx.scene.input.MouseEvent.MOUSE_CLICKED,
                        0,
                        0,
                        0,
                        0,
                        javafx.scene.input.MouseButton.PRIMARY,
                        2,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        true,
                        new javafx.scene.input.PickResult(row, 0, 0)));
        var extra =
                (Stage)
                        javafx.stage.Window.getWindows().stream()
                                .filter(w -> !before.contains(w) && w instanceof Stage)
                                .findFirst()
                                .orElseThrow();
        assertNotSame(master, extra);
        String frozen = ((TextArea) extra.getScene().lookup(".inspector-text")).getText();
        table.getSelectionModel().select(table.getItems().size() - 1);
        assertEquals(frozen, ((TextArea) extra.getScene().lookup(".inspector-text")).getText());
        assertNotEquals(frozen, ((TextArea) master.getScene().lookup(".inspector-text")).getText());
        extra.close();
    }
}
