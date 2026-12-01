package org.magichound.input;

import com.google.gson.*;

import org.magichound.gate.Direction;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/** Newline-delimited chunks. A producer can flush each line for live observation. */
public final class ReadableStream {
    @FunctionalInterface
    public interface Sink {
        void accept(InputChunk chunk) throws Exception;
    }

    public static void read(InputStream stream, Sink sink) throws Exception {
        var reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
        var line = new StringBuilder();
        var block = new char[8192];
        long number = 1;
        for (int n; (n = reader.read(block)) >= 0; ) {
            int start = 0;
            for (int i = 0; i < n; i++) {
                if (block[i] != '\n') continue;
                line.append(block, start, i - start);
                deliver(line.toString(), number++, sink);
                line.setLength(0);
                start = i + 1;
            }
            line.append(block, start, n - start);
            if (line.length() > 24 * 1024 * 1024)
                throw new IOException("Oversized input line " + number);
        }
        if (!line.isEmpty()) deliver(line.toString(), number, sink);
    }

    private static void deliver(String line, long number, Sink sink) throws Exception {
        if (line.isBlank()) return;
        InputChunk chunk;
        try {
            var obj = JsonParser.parseString(line).getAsJsonObject();
            chunk =
                    new InputChunk(
                            obj.get("connection").getAsString(),
                            Direction.valueOf(obj.get("direction").getAsString()),
                            Instant.parse(obj.get("time").getAsString()),
                            Base64.getDecoder().decode(obj.get("bytes").getAsString()));
        } catch (RuntimeException ex) {
            throw new IOException("Invalid input at line " + number, ex);
        }
        sink.accept(chunk);
    }

    public static String line(InputChunk chunk) {
        var obj = new JsonObject();
        obj.addProperty("connection", chunk.connection());
        obj.addProperty("direction", chunk.direction().name());
        obj.addProperty("time", chunk.time().toString());
        obj.addProperty("bytes", Base64.getEncoder().encodeToString(chunk.bytes()));
        return obj.toString();
    }
}
