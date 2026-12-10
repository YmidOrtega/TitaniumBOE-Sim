package com.boe.simulator.protocol.message;

public final class ServerHeartbeatMessage extends HeaderOnlyMessage {
    private static final byte MESSAGE_TYPE = 0x09;

    public ServerHeartbeatMessage() {
        this((byte) 0, 0);
    }

    public ServerHeartbeatMessage(byte matchingUnit, int sequenceNumber) {
        super(matchingUnit, sequenceNumber);
    }

    public ServerHeartbeatMessage(byte[] data) {
        super(data, MESSAGE_TYPE);
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }
}
