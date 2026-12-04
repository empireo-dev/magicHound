package org.magichound;

import static org.junit.jupiter.api.Assertions.*;
import static org.msgpack.value.ValueFactory.*;

import com.google.gson.*;
import com.google.protobuf.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.*;
import org.magichound.cli.AgentCli;
import org.magichound.gate.*;
import org.magichound.input.*;
import org.magichound.session.*;
import org.msgpack.core.MessagePack;
import org.msgpack.value.Value;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

class MmoWorkflowTest {
    static MessageCatalog catalog;
    @TempDir Path dir;

    @BeforeAll
    static void catalog() throws Exception {
        catalog = new MessageCatalog();
    }

    static Value text(String value) {
        return newBinary(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static Value map(String key, Value value) {
        return newMap(Map.of(text(key), value));
    }

    static Value op(String name, Value... args) {
        return newArray(text(name), newArray(args));
    }

    static Value bind(int purpose, int port, boolean tcp) {
        return newArray(
                text("remote-entity"),
                text("192.0.2.8"),
                newInteger(port),
                newInteger(port + 1),
                text("independent-token"),
                newInteger(purpose),
                newInteger(42),
                text("space-instance"),
                newBoolean(tcp));
    }

    static InputChunk rpc(Direction direction, String method, Value args) throws Exception {
        var md = DynamicMessage.newBuilder(catalog.descriptor("mobile.server.Md5OrIndex"));
        md.setField(
                md.getDescriptorForType().findFieldByName("md5"), ByteString.copyFromUtf8(method));
        md.setField(md.getDescriptorForType().findFieldByName("index"), -1);
        var body = DynamicMessage.newBuilder(catalog.descriptor("mobile.server.EntityMessage"));
        body.setField(
                body.getDescriptorForType().findFieldByName("id"),
                ByteString.copyFromUtf8("avatar"));
        body.setField(body.getDescriptorForType().findFieldByName("method"), md.build());
        try (var pack = MessagePack.newDefaultBufferPacker()) {
            pack.packValue(args);
            body.setField(
                    body.getDescriptorForType().findFieldByName("parameters"),
                    ByteString.copyFrom(pack.toByteArray()));
        }
        byte[] bytes = body.build().toByteArray();
        var operation =
                GateOperations.ALL.stream()
                        .filter(
                                o ->
                                        o.direction().equals(direction.key())
                                                && o.name().equals("entity_message"))
                        .findFirst()
                        .orElseThrow();
        return new InputChunk(
                "gate",
                direction,
                Instant.EPOCH,
                ByteBuffer.allocate(bytes.length + 6)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(bytes.length + 2)
                        .putShort((short) operation.ordinal())
                        .put(bytes)
                        .array());
    }

    static RawTraffic raw(String connection, int port) {
        return new RawTraffic(
                new TrafficContext(
                        connection,
                        "UDP",
                        "192.0.2.1:8000",
                        "192.0.2.8:" + port,
                        42,
                        "game.exe",
                        "Unknown",
                        null,
                        null),
                Direction.S2C,
                Instant.EPOCH,
                new byte[] {9, 8, 7},
                0,
                0,
                0,
                "test");
    }

    static DecodedMessage decode(InputChunk chunk, GateConnectionContext context) {
        return new GateDecoder(catalog).decode(chunk.direction(), chunk.bytes(), context);
    }

    @Test
    void actualClientSpaceProxyNameUpdatesAvailabilityWithoutMixingBattleKeys() throws Exception {
        var state =
                decode(
                                rpc(Direction.S2C, "to_bind_space", bind(2, 5000, false)),
                                GateConnectionContext.empty())
                        .nextContext()
                        .mmo();
        for (String kind :
                List.of("SpaceDirectLinkProxy", "SpaceDirect", "BattleDirectLinkProxy")) {
            var key =
                    new DirectLinkKey(
                            1,
                            "hpma-direct",
                            "17965036",
                            "00112233445566778899aabbccddeeff00112233",
                            "192.0.2.8:5001",
                            "KCP_FEC",
                            kind,
                            1,
                            "space-instance",
                            "avatar",
                            "remote-entity",
                            42,
                            "2026-12-03T20:11:15Z");
            var traffic = raw("space-udp", 5001).context().direct(List.of(key));
            var updated = state.observe(traffic);
            assertEquals(!kind.startsWith("Battle"), updated.direct().containsKey("keyAvailable"));
            if (!kind.startsWith("Battle"))
                assertEquals("space-udp", updated.direct().get("keyConnection").getAsString());
        }
    }

    @Test
    void catalogIncludesRetaggedMethodsAndSharedPurposeDispatch() throws Exception {
        assertEquals(
                672, catalog.types().stream().filter(t -> t.tag().contains("::MMO::")).count());
        assertEquals(2711, catalog.rpc(Direction.S2C, "to_bind_space").id());
        assertEquals(
                "MMO::entity_rpc::entity_message::ClientAvatar::to_bind_space",
                DashboardPreset.groupKey(catalog.rpc(Direction.S2C, "to_bind_space").tag()));
        var space =
                decode(
                        rpc(Direction.C2S, "to_bind_kcp_result", bind(2, 5000, false)),
                        GateConnectionContext.empty());
        var battle =
                decode(
                        rpc(Direction.C2S, "to_bind_kcp_result", bind(1, 5000, false)),
                        GateConnectionContext.empty());
        assertEquals(5641, space.type().id());
        assertEquals(4870, battle.type().id());
        assertEquals("Bind failure reported", space.nextContext().mmo().linkState());
        assertEquals("Not observed", battle.nextContext().mmo().linkState());
    }

    @Test
    void batchesKeepUnknownMalformedAmbiguousAndKeywordArguments() throws Exception {
        var input =
                rpc(
                        Direction.S2C,
                        "send_to_space_scene",
                        newArray(
                                text("space"),
                                newArray(
                                        op(
                                                "sync_space_info",
                                                map("use_gate_conn", newBoolean(true))),
                                        op("new_unmapped_operation", newInteger(9)),
                                        newArray(text("broken")),
                                        newArray(
                                                text("sync_add_card"),
                                                newArray(),
                                                map("card_info", newInteger(42))))));
        var result = decode(input, GateConnectionContext.empty());
        assertEquals("Known", result.classification());
        assertEquals(
                List.of("Ambiguous", "Unknown", "Failed", "Known"),
                result.children().stream().map(MmoMessage::classification).toList());
        assertEquals(5, result.children().getFirst().candidates().size());
        assertEquals(5377, result.children().getLast().type().id());
        assertEquals(true, result.nextContext().mmo().useGateConnection());
        assertEquals(4, result.children().size());
        assertEquals("rpc/scene_operations/3", result.children().getLast().path());
        assertEquals(42, result.children().getLast().arguments().get("card_info").getAsInt());
    }

    @Test
    void outgoingAndNestedManagerOperationsUseLibraryIds() throws Exception {
        var input =
                rpc(
                        Direction.C2S,
                        "send_to_space_scene",
                        newArray(
                                text("op_call_item_mgr_method"),
                                newArray(text("end_op_crucible"), newInteger(8)),
                                newMap(Map.of())));
        var result = decode(input, GateConnectionContext.empty());
        assertEquals(5096, result.children().getFirst().type().id());
        assertEquals(5193, result.children().getFirst().children().getFirst().type().id());
    }

    @Test
    void unavailableNestedCodecKeepsItsClassifiedParentAndOpaqueValue() throws Exception {
        Value opaque = newBinary(new byte[] {1, 2, 3});
        var input =
                rpc(
                        Direction.S2C,
                        "send_to_space_scene",
                        newArray(
                                text("space"),
                                newArray(
                                        op(
                                                "op_sync_owner_beast_info_cb",
                                                text("owner"),
                                                newArray(opaque)))));
        var message = decode(input, GateConnectionContext.empty()).children().getFirst();
        assertEquals(5241, message.type().id());
        assertEquals("Known", message.classification());
        var encoded = message.children().getFirst();
        assertEquals("Unknown", encoded.classification());
        assertTrue(encoded.note().contains("session-mmo-decode-beast-record"));
        assertEquals(DecodedValues.encode(opaque), encoded.payload());
    }

    @Test
    void hiddenContextRouteChangesAndDirectEndpointEvidenceRemainSeparate() throws Exception {
        try (var session =
                new CaptureSession(
                        catalog,
                        new SessionStore(dir.resolve("hidden.sqlite")),
                        new DashboardPreset())) {
            session.tracking(false);
            assertTrue(
                    session.accept(
                                    rpc(
                                            Direction.S2C,
                                            "pre_enter_area",
                                            newArray(text("space"), newInteger(4), newInteger(1))))
                            .added()
                            .isEmpty());
            session.accept(rpc(Direction.S2C, "to_bind_space", bind(2, 5000, false)));
            assertNull(session.mmoContext().useGateConnection());
            session.accept(raw("unrelated", 6000));
            assertTrue(session.mmoContext().observedConnections().isEmpty());
            session.accept(raw("space-udp", 5001));
            assertEquals(1, session.mmoContext().observedConnections().size());
            assertEquals("Bind requested; success unobserved", session.mmoContext().linkState());
            session.accept(
                    rpc(
                            Direction.S2C,
                            "send_to_space_scene",
                            newArray(
                                    text("old-space"),
                                    newArray(
                                            op(
                                                    "sync_space_info",
                                                    map("use_gate_conn", newBoolean(true)))))));
            assertNull(session.mmoContext().useGateConnection());
            session.accept(
                    rpc(
                            Direction.S2C,
                            "send_to_space_scene",
                            newArray(
                                    text("space"),
                                    newArray(
                                            op(
                                                    "sync_space_info",
                                                    map("use_gate_conn", newBoolean(true)))))));
            assertEquals("Gate", session.mmoContext().route());
            session.accept(rpc(Direction.C2S, "to_bind_kcp_result", bind(2, 5000, false)));
            assertEquals("Gate", session.mmoContext().route());
            session.accept(rpc(Direction.S2C, "to_bind_space", bind(1, 6000, false)));
            assertEquals("5000", MmoContext.display(session.mmoContext().direct().get("port")));
            session.accept(rpc(Direction.S2C, "to_bind_space", bind(2, 7000, true)));
            assertTrue(session.mmoContext().observedConnections().isEmpty());
            session.accept(
                    rpc(
                            Direction.S2C,
                            "pre_enter_area",
                            newArray(text("next"), newInteger(5), newInteger(1))));
            assertNull(session.mmoContext().useGateConnection());
            session.accept(
                    rpc(
                            Direction.S2C,
                            "send_to_space_scene",
                            newArray(
                                    text("next"),
                                    newArray(op("sync_space_info", newMap(Map.of()))))));
            assertEquals(false, session.mmoContext().useGateConnection());
            assertTrue(session.recordedRows().isEmpty());
        }
    }

    @Test
    void selectedInnerOperationRecordsOriginalFrameAndReopensWithHiddenContext() throws Exception {
        var bundle = dir.resolve("mmo.mhs");
        var preset = new DashboardPreset();
        preset.select("MMO::entity_rpc", false);
        var operation =
                rpc(
                        Direction.C2S,
                        "send_to_space_scene",
                        newArray(
                                text("op_client_send_pos"),
                                newArray(newInteger(1)),
                                newMap(Map.of())));
        try (var session =
                new CaptureSession(catalog, new SessionStore(dir.resolve("live.sqlite")), preset)) {
            session.recording(true);
            assertTrue(
                    session.accept(rpc(Direction.S2C, "to_bind_space", bind(2, 5000, false)))
                            .added()
                            .isEmpty());
            var row = session.accept(operation).added().getFirst();
            assertTrue(row.recorded());
            assertEquals(5019, row.children().getFirst().catalogId());
            assertTrue(row.matches(catalog.type(5019).tag()));
            assertArrayEquals(operation.bytes(), session.inspect(row).frame());
            session.accept(raw("space-udp", 5001));
            session.save(bundle);
        }
        byte[] source = Files.readAllBytes(bundle);
        var opened = SessionStore.open(bundle, dir.resolve("opened.sqlite"));
        try (var store = opened.store()) {
            store.reprocess(catalog);
            try (var session = new CaptureSession(catalog, store, opened.preset())) {
                assertEquals(3, session.recordedRows().size());
                var first = session.inspect(session.recordedRows().get(1));
                assertEquals(
                        "remote-entity",
                        MmoContext.display(first.mmo().direct().get("server_entity_id")));
                assertArrayEquals(operation.bytes(), first.frame());
                var raw = session.recordedRows().getLast();
                assertEquals("MMO::Transport", raw.tag());
                assertNull(session.inspect(raw).decoded());
                assertNotNull(session.inspect(raw).mmo());
            }
        }
        var output = new ByteArrayOutputStream();
        AgentCli.run(
                new String[] {
                    "read", bundle.toString(), "messages", "--catalog", "5019", "--details"
                },
                new PrintStream(output));
        var records =
                JsonParser.parseString(output.toString()).getAsJsonObject().getAsJsonArray("items");
        assertEquals(1, records.size());
        assertEquals(
                5019,
                records.get(0)
                        .getAsJsonObject()
                        .getAsJsonArray("children")
                        .get(0)
                        .getAsJsonObject()
                        .get("catalogId")
                        .getAsInt());
        assertTrue(records.get(0).getAsJsonObject().has("mmo_context"));
        String contextId = records.get(0).getAsJsonObject().get("gate_context_id").getAsString();
        output.reset();
        AgentCli.run(
                new String[] {
                    "read", bundle.toString(), "context", "--type", "mmo", "--id", contextId
                },
                new PrintStream(output));
        var context =
                JsonParser.parseString(output.toString())
                        .getAsJsonObject()
                        .getAsJsonArray("items")
                        .get(0)
                        .getAsJsonObject()
                        .getAsJsonObject("data");
        assertEquals("Bind requested; success unobserved", context.get("linkState").getAsString());
        assertArrayEquals(source, Files.readAllBytes(bundle));
    }

    @Test
    void legacyReplayReconstructsContextBeforeEachFrame() throws Exception {
        try (var store = new SessionStore(dir.resolve("legacy.sqlite"))) {
            long seq = 0;
            for (var chunk :
                    List.of(
                            rpc(Direction.S2C, "to_bind_space", bind(2, 5000, false)),
                            rpc(
                                    Direction.S2C,
                                    "send_to_space_scene",
                                    newArray(
                                            text("space"),
                                            newArray(
                                                    op(
                                                            "sync_space_info",
                                                            map(
                                                                    "use_gate_conn",
                                                                    newBoolean(true)))))))) {
                store.append(
                        new MessageRow(
                                ++seq,
                                Instant.EPOCH,
                                "gate",
                                chunk.direction(),
                                null,
                                "Gate::Unknowns",
                                "unknown",
                                "",
                                true,
                                true),
                        chunk.bytes(),
                        GateConnectionContext.empty());
            }
            store.reprocess(catalog);
            assertEquals(
                    true,
                    new CaptureSession(catalog, store, new DashboardPreset())
                            .inspect(store.rows().getLast())
                            .mmo()
                            .useGateConnection());
            assertEquals(
                    "remote-entity",
                    MmoContext.display(
                            store.frame(2).context().mmo().direct().get("server_entity_id")));
            assertNull(store.frame(1).context().mmo());
        }
    }
}
