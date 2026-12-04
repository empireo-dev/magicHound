package org.magichound.cli;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.*;
import org.magichound.session.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

class AgentCliTest {
    @TempDir Path dir;

    Path sample() throws Exception {
        var bundle = dir.resolve("sample.mhs");
        try (var s =
                new CaptureSession(
                        new MessageCatalog(),
                        new SessionStore(dir.resolve("sample.sqlite")),
                        new DashboardPreset())) {
            s.recording(true);
            for (var c : SyntheticRun.create(new MessageCatalog(), "gate", Instant.EPOCH))
                s.accept(c);
            s.accept(
                    new RawTraffic(
                            context("udp", "UDP"),
                            Direction.S2C,
                            Instant.EPOCH,
                            new byte[] {0, -1, 42},
                            0,
                            0,
                            0,
                            "0"));
            s.accept(
                    new RawTraffic(
                            context("udp", "UDP"),
                            Direction.S2C,
                            Instant.EPOCH,
                            new byte[0],
                            0,
                            0,
                            0,
                            "0"));
            s.tracking(false);
            s.save(bundle);
        }
        return bundle;
    }

    TrafficContext context(String id, String transport) {
        return new TrafficContext(
                id,
                transport,
                "127.0.0.1:1",
                "127.0.0.1:2",
                123,
                "game.exe",
                "Unknown",
                null,
                null);
    }

    String call(Path bundle, String... command) throws Exception {
        var args = new ArrayList<String>(List.of("read", bundle.toString()));
        args.addAll(List.of(command));
        var bytes = new ByteArrayOutputStream();
        try (var out = new PrintStream(bytes, false, StandardCharsets.UTF_8)) {
            AgentCli.run(args.toArray(String[]::new), out);
        }
        return bytes.toString(StandardCharsets.UTF_8);
    }

    JsonObject query(Path bundle, String... command) throws Exception {
        return JsonParser.parseString(call(bundle, command)).getAsJsonObject();
    }

    JsonObject first(JsonObject result) {
        return result.getAsJsonArray("items").get(0).getAsJsonObject();
    }

    @Test
    void sharedDecoderTypedInspectionFiltersPaginationAndSourceStayIntact() throws Exception {
        var bundle = sample();
        byte[] original = Files.readAllBytes(bundle);
        var page = query(bundle, "messages", "--limit", "2");
        assertEquals(21, page.getAsJsonObject("page").get("matched").getAsInt());
        assertEquals(2, page.getAsJsonArray("items").size());
        String after = page.getAsJsonObject("page").get("next_after").getAsString();
        assertTrue(
                first(query(bundle, "messages", "--after", after)).get("sequence").getAsLong()
                        > Long.parseLong(after));
        var rpc = first(query(bundle, "messages", "--name", "update_item", "--details"));
        assertEquals(2821, rpc.get("catalog_id").getAsInt());
        assertEquals(
                42,
                rpc.getAsJsonObject("decoded")
                        .getAsJsonObject("arguments")
                        .get("item_id")
                        .getAsInt());
        assertTrue(
                rpc.getAsJsonObject("decoded")
                        .getAsJsonObject("arguments")
                        .getAsJsonPrimitive("item_id")
                        .isNumber());
        assertFalse(rpc.has("raw"));
        var inspected =
                first(query(bundle, "inspect", rpc.get("sequence").getAsString(), "--raw", "hex"));
        assertTrue(inspected.getAsJsonObject("raw").get("data").getAsString().length() > 12);
        assertEquals(
                1,
                query(
                                bundle,
                                "messages",
                                "--catalog",
                                "2821",
                                "--direction",
                                "in",
                                "--contains",
                                "item_id")
                        .getAsJsonArray("items")
                        .size());
        assertEquals(2, query(bundle, "messages", "--kind", "udp").getAsJsonArray("items").size());
        assertArrayEquals(original, Files.readAllBytes(bundle));
    }

    @Test
    void summariesConnectionsWindowsContextsAndNdjsonExport() throws Exception {
        var bundle = sample();
        assertEquals(21, first(query(bundle, "summary")).get("records").getAsInt());
        assertEquals(2, query(bundle, "connections").getAsJsonArray("items").size());
        assertEquals(
                2,
                first(query(bundle, "stats", "--group", "kind", "--kind", "udp"))
                        .get("records")
                        .getAsInt());
        var rpc = first(query(bundle, "messages", "--name", "update_item"));
        String seq = rpc.get("sequence").getAsString();
        assertEquals(
                3,
                query(bundle, "window", seq, "--preceding", "1", "--following", "1")
                        .getAsJsonArray("items")
                        .size());
        var context =
                first(
                                query(
                                        bundle,
                                        "context",
                                        "--type",
                                        "gate",
                                        "--id",
                                        rpc.get("gate_context_id").getAsString()))
                        .getAsJsonObject("data");
        assertEquals("7", context.getAsJsonObject("salts").get("S2C").getAsString());
        var path = dir.resolve("export.ndjson");
        call(
                bundle,
                "export",
                "--kind",
                "udp",
                "--all",
                "--format",
                "ndjson",
                "--raw",
                "base64",
                "--output",
                path.toString());
        var lines = Files.readAllLines(path);
        assertEquals(4, lines.size());
        assertEquals(
                "meta",
                JsonParser.parseString(lines.getFirst())
                        .getAsJsonObject()
                        .get("type")
                        .getAsString());
        var data = JsonParser.parseString(lines.get(1)).getAsJsonObject().getAsJsonObject("data");
        assertEquals("AP8q", data.getAsJsonObject("raw").get("data").getAsString());
        assertThrows(
                FileAlreadyExistsException.class,
                () -> call(bundle, "export", "--output", path.toString()));
        assertFalse(query(bundle, "events").getAsJsonArray("items").isEmpty());
        assertThrows(
                IllegalArgumentException.class, () -> query(bundle, "messages", "--limit", "0"));
        assertThrows(
                IllegalArgumentException.class,
                () -> query(bundle, "events", "--connection", "udp"));
        assertThrows(IllegalArgumentException.class, () -> query(bundle, "inspect", "99999"));
    }

    @Test
    void replayBeforeFilteringRecoversLegacyMissingSaltAndStaleLabels() throws Exception {
        var source = sample();
        var opened = SessionStore.open(source, dir.resolve("loaded.sqlite"));
        var legacy = dir.resolve("legacy.mhs");
        try (var s = opened.store();
                var broken = new SessionStore(dir.resolve("legacy.sqlite"))) {
            for (var row : s.rows()) {
                var saved = s.frame(row.sequence());
                if (saved.packet() != null) continue;
                broken.append(
                        new MessageRow(
                                row.sequence(),
                                row.time(),
                                row.connection(),
                                row.direction(),
                                null,
                                row.direction().catalogName + "::Gate::Unknowns",
                                "Unknown",
                                "",
                                true,
                                false),
                        saved.bytes(),
                        new GateConnectionContext(
                                saved.context().entities(), saved.context().aliases(), Map.of()));
            }
            broken.save(legacy, new DashboardPreset());
        }
        byte[] original = Files.readAllBytes(legacy);
        var result = query(legacy, "messages", "--name", "update_item", "--details");
        assertEquals(1, result.getAsJsonArray("items").size());
        assertEquals(
                8,
                first(result)
                        .getAsJsonObject("decoded")
                        .getAsJsonObject("arguments")
                        .get("count")
                        .getAsInt());
        assertArrayEquals(original, Files.readAllBytes(legacy));
    }

    @Test
    void udpExportPreservesEmptyDatagramsAndTcpExportReordersWrapGapsAndConflicts()
            throws Exception {
        var sample = sample();
        Path udp = dir.resolve("udp-export");
        call(
                sample,
                "stream",
                "--connection",
                "udp",
                "--direction",
                "in",
                "--output",
                udp.toString());
        assertArrayEquals(
                new byte[] {0, -1, 42}, Files.readAllBytes(udp.resolve("datagram-20.bin")));
        assertEquals(0, Files.size(udp.resolve("datagram-21.bin")));
        var bundle = dir.resolve("tcp.mhs");
        var c = context("tcp", "TCP");
        try (var s =
                new CaptureSession(
                        new MessageCatalog(),
                        new SessionStore(dir.resolve("tcp.sqlite")),
                        new DashboardPreset())) {
            s.recording(true);
            s.accept(
                    new RawTraffic(
                            c, Direction.C2S, Instant.EPOCH, new byte[0], 0xfffffffdL, 0, 2, "0"));
            s.accept(
                    new RawTraffic(
                            c, Direction.C2S, Instant.EPOCH, "CD".getBytes(), 0, 0, 16, "0"));
            s.accept(
                    new RawTraffic(
                            c,
                            Direction.C2S,
                            Instant.EPOCH,
                            "AB".getBytes(),
                            0xfffffffeL,
                            0,
                            16,
                            "0"));
            s.accept(
                    new RawTraffic(
                            c,
                            Direction.C2S,
                            Instant.EPOCH,
                            "AX".getBytes(),
                            0xfffffffeL,
                            0,
                            16,
                            "0"));
            s.accept(
                    new RawTraffic(c, Direction.C2S, Instant.EPOCH, "G".getBytes(), 4, 0, 16, "0"));
            s.accept(new RawTraffic(c, Direction.C2S, Instant.EPOCH, new byte[0], 5, 0, 17, "0"));
            s.save(bundle);
        }
        Path tcp = dir.resolve("tcp-export");
        call(
                bundle,
                "stream",
                "--connection",
                "tcp",
                "--direction",
                "out",
                "--output",
                tcp.toString());
        assertEquals("ABCD", Files.readString(tcp.resolve("chunk-0001.bin")));
        assertEquals("G", Files.readString(tcp.resolve("chunk-0002.bin")));
        var manifest =
                JsonParser.parseString(Files.readString(tcp.resolve("manifest.json")))
                        .getAsJsonObject();
        assertFalse(manifest.get("complete").getAsBoolean());
        assertEquals(
                2,
                manifest.getAsJsonArray("gaps").get(0).getAsJsonObject().get("length").getAsInt());
        assertEquals(1, manifest.getAsJsonArray("conflicts").size());
        assertEquals(4, manifest.getAsJsonArray("source_records").size());
        assertThrows(
                FileAlreadyExistsException.class,
                () ->
                        call(
                                bundle,
                                "stream",
                                "--connection",
                                "tcp",
                                "--direction",
                                "out",
                                "--output",
                                tcp.toString()));
    }

    @Test
    void losslessProjectionKeepsBinaryMapKeysExtensionsAndLargeIntegers() {
        var v =
                org.msgpack.value.ValueFactory.newMap(
                        new org.msgpack.value.Value[] {
                            org.msgpack.value.ValueFactory.newBinary(new byte[] {-1}),
                            org.msgpack.value.ValueFactory.newInteger(
                                    new java.math.BigInteger("18446744073709551615"))
                        });
        var entries = DecodedValues.encode(v).getAsJsonObject().getAsJsonArray("entries");
        assertEquals(
                "/w==",
                entries.get(0)
                        .getAsJsonObject()
                        .getAsJsonObject("key")
                        .get("base64")
                        .getAsString());
        assertEquals(
                "18446744073709551615",
                entries.get(0)
                        .getAsJsonObject()
                        .getAsJsonObject("value")
                        .get("decimal")
                        .getAsString());
        var ext =
                DecodedValues.encode(
                                org.msgpack.value.ValueFactory.newExtension(
                                        (byte) 42, new byte[] {1, 2}))
                        .getAsJsonObject();
        assertEquals(42, ext.get("tag").getAsInt());
        assertEquals("AQI=", ext.get("base64").getAsString());
    }

    @Test
    void executableOutputIsUtf8EvenWhenWindowsConsoleEncodingIsNot() throws Exception {
        var bundle = sample();
        var bytes = new ByteArrayOutputStream();
        var original = System.out;
        try (var legacy =
                new PrintStream(bytes, true, java.nio.charset.Charset.forName("windows-1252"))) {
            System.setOut(legacy);
            org.magichound.Main.main(
                    new String[] {"read", bundle.toString(), "messages", "--kind", "udp"});
        } finally {
            System.setOut(original);
        }
        String text =
                StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(java.nio.ByteBuffer.wrap(bytes.toByteArray()))
                        .toString();
        assertTrue(text.contains("·"));
        assertEquals(
                2, JsonParser.parseString(text).getAsJsonObject().getAsJsonArray("items").size());
    }

    @Test
    void unsignedProtobufIntegersKeepTheirWireValue() throws Exception {
        var field =
                com.google.protobuf.DescriptorProtos.FieldDescriptorProto.newBuilder()
                        .setName("value")
                        .setNumber(1)
                        .setType(
                                com.google.protobuf.DescriptorProtos.FieldDescriptorProto.Type
                                        .TYPE_UINT64);
        var file =
                com.google.protobuf.DescriptorProtos.FileDescriptorProto.newBuilder()
                        .setName("test.proto")
                        .addMessageType(
                                com.google.protobuf.DescriptorProtos.DescriptorProto.newBuilder()
                                        .setName("Unsigned")
                                        .addField(field))
                        .build();
        var descriptor =
                com.google.protobuf.Descriptors.FileDescriptor.buildFrom(
                                file, new com.google.protobuf.Descriptors.FileDescriptor[0])
                        .getMessageTypes()
                        .getFirst();
        var message =
                com.google.protobuf.DynamicMessage.newBuilder(descriptor)
                        .setField(descriptor.findFieldByName("value"), -1L)
                        .build();
        assertEquals(
                "18446744073709551615",
                DecodedValues.encode(message)
                        .getAsJsonObject()
                        .getAsJsonObject("value")
                        .get("decimal")
                        .getAsString());
    }
}
