package com.boe.simulator.protocol.v3;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import com.boe.simulator.protocol.v3.V3Layout.Direction;

public final class V3Codec {

    private static final int FRAME_PREFIX = 4; // StartOfMessage(2) + MessageLength(2)

    private final Direction inbound;

    private V3Codec(Direction inbound) {
        this.inbound = inbound;
    }

    public static V3Codec exchangeSide() {
        return new V3Codec(Direction.MEMBER_TO_CBOE);
    }

    public static V3Codec memberSide() {
        return new V3Codec(Direction.CBOE_TO_MEMBER);
    }

    public V3Message read(InputStream in) throws IOException {
        DataInputStream data = in instanceof DataInputStream d ? d : new DataInputStream(in);
        byte[] prefix = new byte[FRAME_PREFIX];
        data.readFully(prefix);
        ByteBuffer head = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN);
        int startOfMessage = head.getShort(0) & 0xFFFF;
        if (startOfMessage != V3Message.START_OF_MESSAGE)
            throw new V3ProtocolException(String.format("StartOfMessage is %02X %02X, not B0 E3", prefix[0], prefix[1]));
        int length = head.getShort(2) & 0xFFFF;
        if (length + 2 < V3Layout.HEADER_SIZE) throw new V3ProtocolException("MessageLength " + length + " is shorter than the header");

        byte[] bytes = new byte[length + 2];
        System.arraycopy(prefix, 0, bytes, 0, FRAME_PREFIX);
        data.readFully(bytes, FRAME_PREFIX, bytes.length - FRAME_PREFIX);
        return decode(bytes);
    }

    public V3Message decode(byte[] bytes) throws V3ProtocolException {
        int type = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(4) & 0xFFFF;
        V3Layout layout = V3Messages.byType(type);
        if (layout == null || layout.direction() != inbound)
            throw new V3ProtocolException(String.format("MessageType 0x%04X is not a documented %s message", type, inbound));
        if (bytes.length < layout.fixedSize())
            throw new V3ProtocolException(layout.name() + " needs " + layout.fixedSize() + " bytes, got " + bytes.length);

        V3Message message = V3Message.wrap(layout, bytes);
        int expected = layout.sizeWith(message.groupEntries());
        boolean extensible = inbound == Direction.CBOE_TO_MEMBER && layout.groupCount() == null; // p.11
        if (extensible ? bytes.length < expected : bytes.length != expected)
            throw new V3ProtocolException(layout.name() + " must be " + expected + " bytes, got " + bytes.length);
        return message;
    }
}
