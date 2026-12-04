package org.magichound.ui;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.SyntheticRun;

import java.nio.file.Path;
import java.time.Instant;

class LiveContextTest {
    @TempDir Path dir;

    @Test
    void openingRecordingKeepsPartialLiveFramesAndRoutingWhilePausingPanels() throws Exception {
        var catalog = new MessageCatalog();
        try (var workspace = new Workspace(dir, catalog)) {
            var file = dir.resolve("empty.mhs");
            try (var empty = org.magichound.session.SessionStore.memory()) {
                empty.save(file, workspace.run.preset);
            }
            var chunks = SyntheticRun.create(catalog, "live", Instant.EPOCH);
            workspace.run.tracking(false);
            // Through first half of indexed update_item; all prior setup is hidden.
            for (var chunk : chunks.subList(0, 31))
                assertTrue(workspace.run.accept(chunk).added().isEmpty());
            assertEquals("7", workspace.run.context("live").salts().get(Direction.S2C));
            workspace.replace(file);
            assertFalse(workspace.run.tracking());
            workspace.run.tracking(true);
            var added = workspace.run.accept(chunks.get(31)).added();
            assertEquals(1, added.size());
            var result = workspace.run.inspect(added.getFirst()).decoded();
            assertEquals("update_item", result.method());
            assertEquals("42", result.arguments().get("item_id"));
            assertTrue(result.target().contains("ClientAvatar"));
        }
    }

    @Test
    void hiddenPayloadIsSkippedButEntityAndSaltContextStillAdvance() throws Exception {
        var catalog = new MessageCatalog();
        var decoder = new GateDecoder(catalog);
        var context = GateConnectionContext.empty();
        var readerC = new GateFrameReader();
        var readerS = new GateFrameReader();
        var frames = new java.util.ArrayList<org.magichound.input.InputChunk>();
        for (var c : SyntheticRun.create(catalog, "live", Instant.EPOCH))
            (c.direction() == Direction.C2S ? readerC : readerS)
                    .accept(
                            c.bytes(),
                            bytes ->
                                    frames.add(
                                            new org.magichound.input.InputChunk(
                                                    c.connection(),
                                                    c.direction(),
                                                    c.time(),
                                                    bytes)));
        for (var frame : frames) {
            var result = decoder.decode(frame.direction(), frame.bytes(), context, tag -> false);
            context = result.nextContext();
            assertTrue(result.arguments().isEmpty());
            if (result.operation().equals("create_entity")) assertNull(result.payload());
            if ("update_item".equals(result.method())) {
                assertNull(result.payload());
                assertTrue(result.target().contains("ClientAvatar"));
            }
        }
        assertEquals("7", context.salts().get(Direction.S2C));
        assertFalse(context.aliases().isEmpty());
    }
}
