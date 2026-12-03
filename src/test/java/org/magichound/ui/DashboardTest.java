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
                            ((Button) window.getScene().lookup(".primary")).fire();
                            assertEquals(
                                    2,
                                    window.getScene().getRoot().lookupAll(".traffic-panel").size());
                            assertNotNull(window.getScene().lookup("#connection-executable"));
                            var groups =
                                    ((TreeView<?>) window.getScene().lookup(".tree-view"))
                                            .getRoot()
                                            .getChildren();
                            assertEquals(
                                    java.util.Set.of("Gate", "TCP", "UDP"),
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
                                ((TextArea) root.lookup(".inspector-text"))
                                        .getText()
                                        .contains("00 ff 2a"));
                        table.getSelectionModel().select(16);
                        assertTrue(
                                ((TextArea) root.lookup(".inspector-text"))
                                        .getText()
                                        .contains("update_item"));
                        var sessionMenu =
                                root.lookupAll(".menu-button").stream()
                                        .map(n -> (MenuButton) n)
                                        .filter(b -> "Session".equals(b.getText()))
                                        .findFirst()
                                        .orElseThrow();
                        sessionMenu.getItems().stream()
                                .filter(item -> item.getText().equals("Save"))
                                .findFirst()
                                .orElseThrow()
                                .fire();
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
                        var text = (TextArea) stage.getScene().lookup(".inspector-text");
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
}
