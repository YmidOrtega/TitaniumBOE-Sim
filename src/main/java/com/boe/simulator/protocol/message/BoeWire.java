package com.boe.simulator.protocol.message;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public final class BoeWire {
    public static final byte START_OF_MESSAGE = (byte) 0xBA;
    // StartOfMessage(2) + MessageLength(2) + MessageType(1) + MatchingUnit(1) + SequenceNumber(4)
    public static final int HEADER_SIZE = 10;

    private BoeWire() {
    }

    // MessageLength counts every byte after StartOfMessage
    public static ByteBuffer header(int totalSize, byte messageType, byte matchingUnit, int sequenceNumber) {
        return ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
                .put(START_OF_MESSAGE).put(START_OF_MESSAGE)
                .putShort((short) (totalSize - 2))
                .put(messageType)
                .put(matchingUnit)
                .putInt(sequenceNumber);
    }

    // Header + TransactionTime(8) + ClOrdID(20): the common prefix of order responses
    public static ByteBuffer orderHeader(int totalSize, byte messageType, byte matchingUnit, int sequenceNumber,
                                         long transactTime, String clOrdID) {
        ByteBuffer buf = header(totalSize, messageType, matchingUnit, sequenceNumber).putLong(transactTime);
        putText(buf, clOrdID, 20);
        return buf;
    }

    // ASCII, NUL-padded on the right, truncated to len
    public static byte[] text(String s, int len) {
        byte[] bytes = new byte[len];
        if (s != null && !s.isEmpty()) {
            byte[] src = s.getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(src, 0, bytes, 0, Math.min(src.length, len));
        }
        return bytes;
    }

    public static void putText(ByteBuffer buf, String s, int len) {
        buf.put(text(s, len));
    }

    public static String readText(ByteBuffer buf, int len) {
        byte[] bytes = new byte[len];
        buf.get(bytes);
        return stripNul(bytes);
    }

    public static String stripNul(byte[] b) {
        return stripNul(b, 0, b.length);
    }

    public static String stripNul(byte[] b, int offset, int len) {
        int end = offset + len;
        while (end > offset && b[end - 1] == 0) end--;
        return new String(b, offset, end - offset, StandardCharsets.US_ASCII);
    }
}
