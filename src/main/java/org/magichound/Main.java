package org.magichound;

import org.magichound.catalog.MessageCatalog;
import org.magichound.input.*;
import org.magichound.session.*;
import org.magichound.ui.Dashboard;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;

public final class Main {
    public static void main(String[] args) {
        try {
            run(args);
        } catch (Exception ex) {
            if (args.length > 0 && args[0].equals("read"))
                org.magichound.cli.AgentCli.error(
                        ex,
                        new java.io.PrintStream(
                                System.err, true, java.nio.charset.StandardCharsets.UTF_8));
            else System.err.println("Magic Hound: " + ex.getMessage());
            System.exit(1);
        }
    }

    static void run(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("read")) {
            org.magichound.cli.AgentCli.run(
                    args,
                    new java.io.PrintStream(
                            System.out, true, java.nio.charset.StandardCharsets.UTF_8));
            return;
        }
        if (args.length == 0 || args[0].equals("gui")) {
            javafx.application.Application.launch(
                    Dashboard.class,
                    Arrays.copyOfRange(args, Math.min(1, args.length), args.length));
            return;
        }
        if (args[0].equals("help") || args[0].equals("--help")) {
            System.out.println(
                    """
                    magic-hound gui [session.mhs]
                    magic-hound demo OUTPUT.mhs
                    magic-hound sample                  emit synthetic readable input to stdout
                    magic-hound capture OUTPUT.mhs [input.ndjson]   default input is stdin
                    magic-hound interfaces
                    magic-hound sniff OUTPUT.mhs INTERFACE SERVER_PORT [SECONDS]
                    magic-hound pcap OUTPUT.mhs FILE SERVER_PORT [GATE_KEYLOG.ndjson]
                    magic-hound list SESSION.mhs
                    magic-hound inspect SESSION.mhs SEQUENCE
                    magic-hound reprocess SOURCE.mhs OUTPUT.mhs
                    magic-hound read SESSION.mhs COMMAND [options]   agent analysis; read --help

                    sniff/pcap decrypt protected gateway traffic when a keylog is
                    available: pass a keylog file to pcap, or set HPMA_GATE_KEYLOG
                    (file) and/or HPMA_GATE_KEYLOG_ADDR (host:port to receive keys
                    over UDP). Without a keylog the TCP payload is read as-is.
                    """);
            return;
        }
        var catalog = new MessageCatalog();
        if (args[0].equals("interfaces")) {
            WiresharkCapture.interfaces().forEach(System.out::println);
            return;
        }
        if (args[0].equals("sample")) {
            for (var chunk : SyntheticRun.create(catalog, "synthetic-gate", Instant.EPOCH))
                System.out.println(ReadableStream.line(chunk));
            return;
        }
        if (args.length < 2)
            throw new IllegalArgumentException("Expected a session path. Use --help.");
        if (Set.of("demo", "capture", "sniff", "pcap").contains(args[0])) {
            boolean valid =
                    switch (args[0]) {
                        case "demo" -> args.length == 2;
                        case "capture" -> args.length == 2 || args.length == 3;
                        case "sniff" -> args.length == 4 || args.length == 5;
                        default -> args.length == 4 || args.length == 5; // pcap [+ keylog]
                    };
            if (!valid) throw new IllegalArgumentException("Invalid arguments. Use --help.");
            CliCapture.record(catalog, args, Main::printRow);
            return;
        }
        Path file = Path.of(args[1]);
        Path directory = Files.createTempDirectory("magic-hound-cli-");
        Path working = directory.resolve("working.sqlite");
        try {
            switch (args[0]) {
                case "reprocess" -> {
                    if (args.length != 3)
                        throw new IllegalArgumentException(
                                "Expected source and new output session paths");
                    Path output = Path.of(args[2]).toAbsolutePath();
                    if (Files.exists(output))
                        throw new IllegalArgumentException(
                                "Output already exists; choose a new filename");
                    var opened = SessionStore.open(file, working);
                    try (var store = opened.store()) {
                        System.out.println("Reprocessed: " + store.reprocess(catalog));
                        store.save(output, opened.preset());
                    }
                }
                case "list", "inspect" -> {
                    var opened = SessionStore.open(file, working);
                    try (var run = new CaptureSession(catalog, opened.store(), opened.preset())) {
                        if (args[0].equals("list")) run.recordedRows().forEach(Main::printRow);
                        else {
                            if (args.length != 3)
                                throw new IllegalArgumentException("Expected a message sequence");
                            long seq = Long.parseLong(args[2]);
                            var row =
                                    run.recordedRows().stream()
                                            .filter(r -> r.sequence() == seq)
                                            .findFirst()
                                            .orElseThrow(
                                                    () ->
                                                            new IllegalArgumentException(
                                                                    "Unknown sequence " + seq));
                            printRow(row);
                            System.out.println(InspectorText.format(run.inspect(row)));
                        }
                    }
                }
                default -> throw new IllegalArgumentException("Unknown command. Use --help.");
            }
        } finally {
            Files.deleteIfExists(working);
            Files.deleteIfExists(directory);
        }
    }

    private static void printRow(MessageRow row) {
        System.out.printf(
                "%d\t%s\t%s\t%s\t%s\t%s%n",
                row.sequence(),
                row.time(),
                row.connection(),
                row.direction(),
                row.label(),
                row.summary());
    }
}
