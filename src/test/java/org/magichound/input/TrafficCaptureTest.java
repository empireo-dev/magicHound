package org.magichound.input;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.magichound.gate.Direction;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

class TrafficCaptureTest {
    private static final String LOCAL = "192.0.2.1:12345", REMOTE = "192.0.2.2:43210";
    private final List<RawTraffic> raw = new ArrayList<>();
    private final List<InputChunk> decoded = new ArrayList<>();
    private final List<TrafficContext> contexts = new ArrayList<>();
    private final GateKeyLog keys = new GateKeyLog();
    private final TrafficCapture capture =
            new TrafficCapture(
                    Path.of("game.exe"),
                    keys,
                    decoded::add,
                    new RawTraffic.Sink() {
                        public void accept(RawTraffic t) {
                            raw.add(t);
                        }

                        public void context(TrafficContext c) {
                            contexts.add(c);
                        }
                    },
                    s -> {},
                    warning -> fail(warning));

    private String direct(String type, long pid) {
        return "{\"v\":1,\"protocol\":\"hpma-direct\",\"seed\":1234567890123456789,"
                + "\"key\":\"00112233445566778899aabbccddeeff00112233\",\"remote\":\""
                + REMOTE
                + "\","
                + "\"transport\":\"KCP\",\"direct_type\":\""
                + type
                + "\",\"channel\":1,"
                + "\"instance_uid\":\"instance\",\"avatar_id\":\"avatar\",\"server_entity\":\"entity\","
                + "\"pid\":"
                + pid
                + ",\"time\":\"1970-01-01T00:00:00Z\"}";
    }

    @Test
    void directKeysStaySeparateAndLateArrivalUpdatesConnection() throws Exception {
        owners("UDP", LOCAL);
        capture.accept(packet("space", false, 0, 0, new byte[] {1}, "UDP"));
        assertTrue(keys.add(direct("SpaceDirect", 42)));
        assertTrue(keys.keyForSeed(1234567890123456789L).isEmpty());
        assertTrue(keys.keyForRemote(REMOTE).isEmpty());
        capture.tick();
        assertEquals(1, contexts.getLast().directKeys().size());
        assertEquals("1234567890123456789", contexts.getLast().directKeys().getFirst().seed());
        assertTrue(raw.getFirst().context().directKeys().isEmpty());
        assertTrue(keys.add(direct("BattleDirect", 43)));
        capture.tick();
        assertEquals(1, contexts.getLast().directKeys().size());
    }

    @Test
    void directKeyBeforePackets() throws Exception {
        owners("UDP", LOCAL);
        assertTrue(keys.add(direct("BattleDirect", 42)));
        capture.accept(packet("battle", false, 0, 0, new byte[] {2}, "UDP"));
        assertEquals(
                "BattleDirect", raw.getFirst().context().directKeys().getFirst().direct_type());
        assertFalse(
                keys.add(
                        direct("SpaceDirect", 42)
                                .replace("00112233445566778899aabbccddeeff00112233", "aa")));
    }

    @Test
    void ambiguousEndpointDoesNotAssignKeyToEitherFlow() throws Exception {
        owners("UDP", LOCAL);
        capture.accept(packet("a", false, 0, 0, new byte[] {1}, "UDP"));
        capture.accept(packet("b", false, 0, 0, new byte[] {1}, "UDP"));
        keys.add(direct("SpaceDirect", 42));
        capture.tick();
        assertTrue(contexts.stream().allMatch(c -> c.directKeys().isEmpty()));
    }

    @Test
    void lateKeySurvivesSessionSave(@org.junit.jupiter.api.io.TempDir Path directory)
            throws Exception {
        owners("UDP", LOCAL);
        capture.accept(packet("a", false, 0, 0, new byte[] {1}, "UDP"));
        var file = directory.resolve("direct.mhs");
        try (var store =
                new org.magichound.session.SessionStore(directory.resolve("source.sqlite"))) {
            var packet = raw.getFirst();
            store.append(
                    new org.magichound.session.MessageRow(
                            1,
                            Instant.EPOCH,
                            "a",
                            Direction.C2S,
                            null,
                            "UDP::Unknowns",
                            "UDP datagram",
                            "",
                            true,
                            false),
                    new org.magichound.session.SessionStore.SavedFrame(
                            packet.bytes(),
                            org.magichound.gate.GateConnectionContext.empty(),
                            packet.context(),
                            new org.magichound.session.SessionStore.PacketMetadata(
                                    0, 0, 0, "adapter", 1)));
            keys.add(direct("SpaceDirect", 42));
            capture.tick();
            store.updateConnection(contexts.getLast());
            store.save(file, new org.magichound.session.DashboardPreset());
        }
        try (var store =
                org.magichound.session.SessionStore.open(file, directory.resolve("copy.sqlite"))
                        .store()) {
            assertTrue(store.frame(1).transport().directKeys().isEmpty());
            assertEquals(
                    "00112233445566778899aabbccddeeff00112233",
                    store.latestConnection("a").directKeys().getFirst().key());
        }
    }

    @AfterEach
    void close() {
        capture.close();
    }

    private void owners(String protocol, String local) throws Exception {
        var list = List.of(new ProcessConnectionWatcher.Endpoint(42, local, REMOTE, protocol));
        capture.owners(new ProcessConnectionWatcher.Snapshot(List.of(42L), list, list, null));
    }

    private WiresharkCapture.Packet packet(
            String id, boolean inbound, long seq, int flags, byte[] bytes, String protocol) {
        return new WiresharkCapture.Packet(
                id,
                Instant.EPOCH.plusNanos(seq),
                inbound ? REMOTE : LOCAL,
                inbound ? LOCAL : REMOTE,
                seq,
                flags,
                bytes,
                protocol,
                99,
                "adapter-1");
    }

    @Test
    void lateOwnershipPreservesUnknownTcpMidstreamAndRetransmitsVerbatim() throws Exception {
        byte[] bytes = {1, 2, -1, 4, 0};
        var p = packet("tcp", false, 800, 24, bytes, "TCP");
        capture.accept(p);
        capture.accept(p);
        assertTrue(raw.isEmpty());
        owners("TCP", LOCAL);
        assertEquals(2, raw.size());
        assertArrayEquals(bytes, raw.getFirst().bytes());
        assertEquals(800, raw.getFirst().sequence());
        assertEquals(99, raw.getFirst().acknowledgement());
        assertEquals(p.time(), raw.getFirst().time());
        assertEquals("TCP::Unknowns", raw.getFirst().tag());
        assertTrue(decoded.isEmpty());
        capture.accept(packet("tcp", true, 900, 24, bytes, "TCP"));
        assertEquals(Direction.S2C, raw.getLast().direction());
    }

    @Test
    void udpWildcardOwnershipAcceptsBothDirectionsAndEmptyDatagramsOnlyWhileOwned()
            throws Exception {
        owners("UDP", "0.0.0.0:12345");
        capture.accept(packet("udp", false, 0, 0, new byte[] {0, 1, 2}, "UDP"));
        capture.accept(packet("udp", true, 0, 0, new byte[0], "UDP"));
        assertEquals(
                List.of(Direction.C2S, Direction.S2C),
                raw.stream().map(RawTraffic::direction).toList());
        assertEquals("UDP::Unknowns", raw.getFirst().tag());
        assertEquals(0, raw.getLast().bytes().length);
        capture.owners(
                new ProcessConnectionWatcher.Snapshot(List.of(), List.of(), List.of(), null));
        capture.accept(packet("udp", false, 1, 0, new byte[] {3}, "UDP"));
        assertEquals(2, raw.size());
        assertTrue(decoded.isEmpty());
    }

    @Test
    void unrelatedTrafficNeverLeaksAndIpv6BindingsAreNormalized() throws Exception {
        owners("TCP", "192.0.2.1:9999");
        capture.accept(packet("tcp", false, 100, 2, new byte[0], "TCP"));
        capture.accept(packet("tcp", false, 101, 24, new byte[] {1, 2, 3}, "TCP"));
        capture.accept(packet("udp", false, 0, 0, new byte[] {4}, "UDP"));
        capture.tick();
        assertTrue(raw.isEmpty());
        assertTrue(TrafficCapture.endpoint("[::]:123", "[2001:db8::1]:123", true));
        assertTrue(TrafficCapture.endpoint("[0:0:0:0:0:0:0:1]:123", "[::1]:123", false));
        assertFalse(TrafficCapture.endpoint("0.0.0.0:124", "192.0.2.1:123", true));
    }

    @Test
    void protectedGateKeepsCiphertextAndLateKeyAlongsideReadableFrames() throws Exception {
        GateTransportTest.fixtures();
        owners("TCP", LOCAL);
        capture.accept(packet("gate", false, 100, 2, new byte[0], "TCP"));
        capture.accept(packet("gate", true, 200, 18, new byte[0], "TCP"));
        var wire = GateTransportTest.protectedWire(true);
        capture.accept(packet("gate", false, 101, 24, wire.get(Direction.C2S), "TCP"));
        capture.accept(packet("gate", true, 201, 24, wire.get(Direction.S2C), "TCP"));
        assertArrayEquals(wire.get(Direction.C2S), raw.get(2).bytes());
        assertArrayEquals(wire.get(Direction.S2C), raw.get(3).bytes());
        keys.add(
                "{\"seed\":1234,\"key\":\""
                        + HexFormat.of().formatHex(GateTransportTest.KEY)
                        + "\"}");
        capture.tick();
        assertEquals(HexFormat.of().formatHex(GateTransportTest.KEY), contexts.getLast().gateKey());
        assertFalse(decoded.isEmpty());
        capture.accept(packet("gate", false, 9999, 16, new byte[0], "TCP"));
        assertEquals("Gate::Transport", raw.getLast().tag());
    }

    @Test
    void tsharkFieldsKeepUdpPayloadAndTcpSequenceInformation() throws Exception {
        String[] fields = new String[19];
        Arrays.fill(fields, "");
        fields[0] = "1234.000000123";
        fields[8] = "192.0.2.1";
        fields[9] = "192.0.2.2";
        fields[12] = "4";
        fields[13] = "100";
        fields[14] = "200";
        fields[15] = "00:fe:ff";
        fields[17] = "1";
        fields[18] = "11";
        var udp = WiresharkCapture.parsePacket(String.join("\t", fields), "source");
        assertEquals("UDP", udp.protocol());
        assertArrayEquals(new byte[] {0, -2, -1}, udp.bytes());
        assertEquals(Instant.ofEpochSecond(1234, 123), udp.time());
        fields[1] = "8";
        fields[2] = "100";
        fields[3] = "200";
        fields[4] = "4294967295";
        fields[5] = "0x0018";
        fields[6] = "3";
        fields[7] = "01:02:03";
        fields[16] = "4294967294";
        var tcp = WiresharkCapture.parsePacket(String.join("\t", fields), "source");
        assertEquals(4294967295L, tcp.sequence());
        assertEquals(4294967294L, tcp.acknowledgement());
        assertEquals("TCP", tcp.protocol());
        fields[6] = "4";
        var partial = WiresharkCapture.parsePacket(String.join("\t", fields), "source");
        assertEquals(4, partial.expectedLength());
        assertArrayEquals(new byte[] {1, 2, 3}, partial.bytes());
    }
}
