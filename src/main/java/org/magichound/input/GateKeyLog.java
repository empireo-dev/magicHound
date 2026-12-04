package org.magichound.input;

import com.google.gson.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gateway RC4 session keys shared out of band by the patched client. Records are the {@code
 * hpma-gate} JSON objects defined in the gate-keylog SPEC, read from a keylog file and/or received
 * as UDP datagrams. Lookup is by the plaintext gateway {@code seed}, with the dialed {@code remote}
 * endpoint as a fallback.
 *
 * <p>A displayed "transport key availability" comes from this store.
 */
public final class GateKeyLog implements Closeable {
    private final Map<Long, byte[]> bySeed = new ConcurrentHashMap<>();
    private final Map<String, byte[]> byRemote = new ConcurrentHashMap<>();
    private final java.util.Set<DirectLinkKey> direct = ConcurrentHashMap.newKeySet();

    public java.util.List<DirectLinkKey> directKeys() {
        return direct.stream()
                .sorted(java.util.Comparator.comparing(DirectLinkKey::timestamp))
                .toList();
    }

    private volatile int count;
    private volatile String listening;
    private DatagramSocket udp;
    private Thread udpWorker;

    public static GateKeyLog open(Path file, Integer udpPort) throws IOException {
        var log = new GateKeyLog();
        if (file != null) log.loadFile(file);
        if (udpPort != null) log.listenUdp(udpPort);
        return log;
    }

    /** Read every record currently in a keylog file. Safe to call again as it grows. */
    public void loadFile(Path file) throws IOException {
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) add(line);
    }

    /** Parse and store one record line. Malformed or incomplete records are ignored. */
    public boolean add(String line) {
        if (line == null || line.isBlank()) return false;
        try {
            var obj = JsonParser.parseString(line).getAsJsonObject();
            String protocol = obj.has("protocol") ? obj.get("protocol").getAsString() : "hpma-gate";
            if (protocol.equals("hpma-direct")) {
                var record = new Gson().fromJson(obj, DirectLinkKey.class);
                if (record.v() != 1
                        || record.pid() <= 0
                        || record.channel() < 0
                        || record.remote() == null
                        || !record.remote().contains(":")
                        || record.direct_type() == null
                        || record.direct_type().isBlank()
                        || record.instance_uid() == null
                        || record.avatar_id() == null
                        || record.server_entity() == null
                        || !java.util.Set.of("TCP", "KCP", "KCP_FEC", "KCP-FEC")
                                .contains(record.transport())
                        || HexFormat.of().parseHex(record.key()).length != 20) return false;
                new java.math.BigInteger(record.seed());
                record.timestamp();
                direct.add(record);
                return true;
            }
            if (!protocol.equals("hpma-gate")) return false;
            var keyField = obj.get("key");
            if (keyField == null || keyField.isJsonNull()) return false;
            byte[] key = HexFormat.of().parseHex(keyField.getAsString().trim());
            if (key.length == 0) return false;
            boolean stored = false;
            if (obj.has("seed") && !obj.get("seed").isJsonNull()) {
                bySeed.put(obj.get("seed").getAsLong(), key);
                stored = true;
            }
            if (obj.has("remote") && !obj.get("remote").isJsonNull()) {
                var remote = obj.get("remote").getAsString();
                if (!remote.isBlank()) {
                    byRemote.put(remote, key);
                    stored = true;
                }
            }
            if (stored) count++;
            return stored;
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    public Optional<byte[]> keyForSeed(long seed) {
        return Optional.ofNullable(bySeed.get(seed));
    }

    public Optional<byte[]> keyForRemote(String remote) {
        return remote == null ? Optional.empty() : Optional.ofNullable(byRemote.get(remote));
    }

    public int size() {
        return count;
    }

    /** One line for the Context panel's "Session key" field. */
    public String summary() {
        var parts = new ArrayList<String>();
        parts.add(count + (count == 1 ? " key" : " keys"));
        if (listening != null) parts.add(listening);
        return String.join(" · ", parts);
    }

    public void listenUdp(int port) throws IOException {
        udp = new DatagramSocket(new InetSocketAddress("127.0.0.1", port));
        listening = "UDP " + udp.getLocalPort();
        udpWorker =
                Thread.startVirtualThread(
                        () -> {
                            var buffer = new byte[65535];
                            while (!udp.isClosed()) {
                                try {
                                    var packet = new DatagramPacket(buffer, buffer.length);
                                    udp.receive(packet);
                                    add(
                                            new String(
                                                    packet.getData(),
                                                    packet.getOffset(),
                                                    packet.getLength(),
                                                    StandardCharsets.UTF_8));
                                } catch (IOException closed) {
                                    return;
                                }
                            }
                        });
    }

    @Override
    public void close() {
        if (udp != null) udp.close();
        if (udpWorker != null) udpWorker.interrupt();
    }
}
