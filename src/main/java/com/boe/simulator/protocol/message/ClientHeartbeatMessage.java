package com.boe.simulator.protocol.message;

public final class ClientHeartbeatMessage extends HeaderOnlyMessage {
    private static final byte MESSAGE_TYPE = 0x03;

    public ClientHeartbeatMessage() {
        this((byte) 0, 0);
    }

    public ClientHeartbeatMessage(byte matchingUnit, int sequenceNumber) {
        super(matchingUnit, sequenceNumber);
    }

    public ClientHeartbeatMessage(byte[] data) {
        super(data, MESSAGE_TYPE);
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }
}
