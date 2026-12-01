package org.magichound.input;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.io.*;

class TcpReassemblerTest {
    @Test
    void gapsRetransmitsOverlapAndSequenceWrap() throws Exception {
        var stream = new TcpReassembler();
        var output = new ByteArrayOutputStream();
        stream.segment(0xfffffffdL, true, new byte[0], output::writeBytes);
        stream.segment(1, false, new byte[] {4, 5}, output::writeBytes);
        stream.segment(0xfffffffeL, false, new byte[] {1, 2}, output::writeBytes);
        stream.segment(0xffffffffL, false, new byte[] {2, 3, 4}, output::writeBytes);
        stream.segment(1, false, new byte[] {4, 5}, output::writeBytes);
        stream.finish();
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5}, output.toByteArray());
    }

    @Test
    void gapsAndMidstreamStartsAreReported() throws Exception {
        var reader = new TcpReassembler();
        assertThrows(
                IOException.class, () -> reader.segment(40, false, new byte[] {1}, b -> fail()));
        reader.segment(100, true, new byte[0], b -> fail());
        reader.segment(104, false, new byte[] {8}, b -> fail());
        assertThrows(EOFException.class, reader::finish);
    }
}
