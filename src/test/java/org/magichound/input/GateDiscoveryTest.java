package org.magichound.input;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.magichound.gate.Direction;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.*;

class GateDiscoveryTest {
    private static final String LOCAL = "192.0.2.1:54321", REMOTE = "192.0.2.2:39781";
    private final List<InputChunk> output = new ArrayList<>();
    private final List<GateDiscovery.Status> statuses = new ArrayList<>();
    private final GateKeyLog keys = new GateKeyLog();
    private final GateDiscovery discovery = new GateDiscovery(keys, output::add, statuses::add);

    @BeforeAll
    static void fixture() throws Exception {
        GateTransportTest.fixtures();
    }

    private ProcessConnectionWatcher.Snapshot owner() {
        var endpoints = List.of(new ProcessConnectionWatcher.Endpoint(123, LOCAL, REMOTE));
        return new ProcessConnectionWatcher.Snapshot(List.of(123L), endpoints, endpoints, null);
    }

    private void packet(String id, boolean inbound, long seq, int flags, byte[] bytes)
            throws Exception {
        discovery.accept(
                new WiresharkCapture.Packet(
                        id,
                        Instant.EPOCH,
                        inbound ? REMOTE : LOCAL,
                        inbound ? LOCAL : REMOTE,
                        seq,
                        flags,
                        bytes));
    }

    private void exchange(String id) throws Exception {
        packet(id, false, 100, 2, new byte[0]);
        packet(id, true, 200, 18, new byte[0]);
        var wire = GateTransportTest.protectedWire(true);
        for (var direction : Direction.values()) {
            var bytes = wire.get(direction);
            boolean inbound = direction == Direction.S2C;
            long seq = inbound ? 201 : 101;
            // Fragment handshake and ciphertext; include retransmits.
            for (int offset = 0; offset < bytes.length; offset += 3) {
                var chunk = Arrays.copyOfRange(bytes, offset, Math.min(offset + 3, bytes.length));
                packet(id, inbound, seq + offset, 16, chunk);
                packet(id, inbound, seq + offset, 16, chunk);
            }
        }
    }

    private void key() {
        keys.add(
                "{\"seed\":1234,\"key\":\""
                        + HexFormat.of().formatHex(GateTransportTest.KEY)
                        + "\"}");
    }

    @Test
    void identifiesArbitraryPortAfterLateOwnershipAndLateKey() throws Exception {
        exchange("first");
        assertTrue(output.isEmpty(), "No messages from an unowned connection");
        discovery.owners(owner());
        assertTrue(statuses.stream().anyMatch(s -> s.state().contains("waiting for session key")));
        key();
        discovery.tick(); // No further packets needed to release buffered ciphertext.
        for (var direction : Direction.values()) {
            var bytes = new ByteArrayOutputStream();
            output.stream()
                    .filter(c -> c.direction() == direction)
                    .forEach(c -> bytes.writeBytes(c.bytes()));
            assertArrayEquals(
                    GateTransportTest.readableByDirection().get(direction), bytes.toByteArray());
        }
        assertEquals(REMOTE, statuses.getLast().remote());
        assertTrue(statuses.getLast().key());
    }

    @Test
    void unrelatedTrafficCannotBecomeGateAndReconnectIsIndependent() throws Exception {
        discovery.owners(owner());
        key();
        packet("http", false, 100, 2, new byte[0]);
        packet("http", false, 101, 16, "GET / HTTP/1.1\r\n".getBytes());
        assertTrue(output.isEmpty());
        exchange("new-game-connection");
        discovery.tick();
        assertFalse(output.isEmpty());
        assertTrue(output.stream().allMatch(c -> c.connection().equals("new-game-connection")));
    }

    @Test
    void anAlreadyOpenConnectionExplainsWhyHandshakeIsNeeded() throws Exception {
        discovery.owners(owner());
        packet("old", false, 500, 16, new byte[] {1, 2, 3});
        assertTrue(output.isEmpty());
        assertTrue(statuses.getLast().state().contains("reconnect"));
    }

    @Test
    void validGateFromAnotherProcessIsNotDisplayed() throws Exception {
        key();
        exchange("other-process");
        discovery.tick();
        assertTrue(output.isEmpty());
        assertTrue(statuses.isEmpty());
    }
}
