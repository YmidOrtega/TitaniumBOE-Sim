package com.boe.simulator.protocol.message;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoeWireTest {

    @Test
    void header_writesStartLengthTypeUnitAndSequenceLittleEndian() {
        ByteBuffer buf = BoeWire.header(14, (byte) 0x25, (byte) 3, 0x01020304);

        assertEquals(BoeWire.HEADER_SIZE, buf.position());
        assertArrayEquals(new byte[]{
                (byte) 0xBA, (byte) 0xBA,
                12, 0,
                0x25,
                3,
                4, 3, 2, 1,
                0, 0, 0, 0
        }, buf.array());
        assertEquals(ByteOrder.LITTLE_ENDIAN, buf.order());
    }

    @Test
    void text_padsWithNulAndTruncatesToLength() {
        assertArrayEquals(new byte[]{'A', 'B', 0, 0}, BoeWire.text("AB", 4));
        assertArrayEquals(new byte[]{'A', 'B', 'C'}, BoeWire.text("ABCDE", 3));
        assertArrayEquals(new byte[3], BoeWire.text(null, 3));
        assertArrayEquals(new byte[3], BoeWire.text("", 3));
    }

    @Test
    void readText_consumesTheFieldAndDropsTrailingNul() {
        ByteBuffer buf = ByteBuffer.wrap(new byte[]{'O', 'R', 'D', 0, 0, 'X'});

        assertEquals("ORD", BoeWire.readText(buf, 5));
        assertEquals(5, buf.position());
    }

    @Test
    void stripNul_keepsInnerBytesAndReadsAnOffsetWindow() {
        byte[] data = {'x', 'A', 0, 'B', 0, 0, 'y'};

        assertEquals("A\0B", BoeWire.stripNul(data, 1, 5));
        assertEquals("", BoeWire.stripNul(new byte[4]));
        assertEquals("FULL", BoeWire.stripNul(new byte[]{'F', 'U', 'L', 'L'}));
    }
}
