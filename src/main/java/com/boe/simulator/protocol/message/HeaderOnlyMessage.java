package com.boe.simulator.protocol.message;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

// Session messages that are the 10-byte header and nothing else
public abstract sealed class HeaderOnlyMessage extends SessionMessage
        permits ClientHeartbeatMessage,
                LogoutRequestMessage,
                ReplayCompleteMessage,
                ServerHeartbeatMessage {

    // MessageLength of a header-only frame: Length(2) + Type(1) + Unit(1) + Sequence(4)
    private static final int MESSAGE_LENGTH = BoeWire.HEADER_SIZE - 2;

    private byte matchingUnit;
    private int sequenceNumber;

    protected HeaderOnlyMessage(byte matchingUnit, int sequenceNumber) {
        this.matchingUnit = matchingUnit;
        this.sequenceNumber = sequenceNumber;
    }

    protected HeaderOnlyMessage(byte[] data, byte expectedType) {
        if (data == null || data.length < BoeWire.HEADER_SIZE) {
            throw new IllegalArgumentException(getClass().getSimpleName() + " needs " + BoeWire.HEADER_SIZE
                    + " bytes, got " + (data == null ? "null" : data.length));
        }
        if (data[0] != BoeWire.START_OF_MESSAGE || data[1] != BoeWire.START_OF_MESSAGE) {
            throw new IllegalArgumentException("Invalid start of message marker");
        }
        ByteBuffer buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int messageLength = buffer.getShort(2) & 0xFFFF;
        if (messageLength != MESSAGE_LENGTH) {
            throw new IllegalArgumentException("Invalid message length for " + getClass().getSimpleName() + ": " + messageLength);
        }
        if (data[4] != expectedType) {
            throw new IllegalArgumentException(String.format("Invalid message type: expected 0x%02X, got 0x%02X", expectedType, data[4]));
        }
        this.matchingUnit = data[5];
        this.sequenceNumber = buffer.getInt(6);
    }

    @Override
    public byte[] toBytes() {
        return BoeWire.header(BoeWire.HEADER_SIZE, getMessageType(), matchingUnit, sequenceNumber).array();
    }

    public byte getMatchingUnit() { return matchingUnit; }
    public int getSequenceNumber() { return sequenceNumber; }
    public void setMatchingUnit(byte matchingUnit) { this.matchingUnit = matchingUnit; }
    public void setSequenceNumber(int sequenceNumber) { this.sequenceNumber = sequenceNumber; }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "{matchingUnit=" + matchingUnit + ", sequenceNumber=" + sequenceNumber + '}';
    }
}
