package org.magichound.input;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.*;

import java.net.*;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.*;

class ProcessConnectionWatcherTest {
    @Test
    void selectsTcpPeersAndUdpBindingsOfTheTarget() {
        var ids = Set.of(97L);
        assertNull(ProcessConnectionWatcher.parse("TCP 0.0.0.0:123 0.0.0.0:0 LISTENING 97", ids));
        assertEquals(
                "UDP", ProcessConnectionWatcher.parse("UDP 0.0.0.0:123 *:* 97", ids).protocol());
        assertNull(ProcessConnectionWatcher.parse("UDP [::]:123 *:* 98", ids));
        assertNull(ProcessConnectionWatcher.parse("TCP [::1]:13 [::1]:90 ESTABLISHED 98", ids));
        assertEquals(
                "[::1]:90",
                ProcessConnectionWatcher.parse("TCP [::1]:13 [::1]:90 ESTABLISHED 97", ids)
                        .remote());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void observesNewLoopbackConnectionByExecutable() throws Exception {
        var self = ProcessHandle.current();
        var updates = new LinkedBlockingQueue<ProcessConnectionWatcher.Snapshot>();
        var loopback = InetAddress.getByName("127.0.0.1");
        try (var server = new ServerSocket(0, 1, loopback);
                var watcher =
                        new ProcessConnectionWatcher(
                                Path.of(self.info().command().orElseThrow()), updates::add)) {
            var initial = updates.poll(15, TimeUnit.SECONDS);
            assertNotNull(initial);
            assertTrue(initial.pids().contains(self.pid()), initial.toString());
            try (var client = new Socket(loopback, server.getLocalPort());
                    var peer = server.accept()) {
                String expected = "127.0.0.1:" + server.getLocalPort();
                var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (System.nanoTime() < end) {
                    var update = updates.poll(1, TimeUnit.SECONDS);
                    if (update == null) continue;
                    assertNull(update.error());
                    if (update.seen().stream()
                            .anyMatch(
                                    e ->
                                            e.pid() == self.pid()
                                                    && e.remote().equals(expected)
                                                    && e.local()
                                                            .endsWith(":" + client.getLocalPort())))
                        return;
                }
                fail("Target connection was not observed");
            }
        }
    }
}
