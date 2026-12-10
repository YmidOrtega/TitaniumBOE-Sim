package com.boe.simulator.protocol.message;

public final class LogoutRequestMessage extends HeaderOnlyMessage {
    private static final byte MESSAGE_TYPE = 0x02;

    public LogoutRequestMessage() {
        this((byte) 0, 0);
    }

    public LogoutRequestMessage(byte matchingUnit, int sequenceNumber) {
        super(matchingUnit, sequenceNumber);
    }

    public LogoutRequestMessage(byte[] data) {
        super(data, MESSAGE_TYPE);
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }
}
