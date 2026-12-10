package com.boe.simulator.protocol.message;

/**
 * Replay Complete (0x13) — Cboe to Member.
 * Sent after all replayed messages have been delivered; marks end of replay sequence.
 * Source: spec v2.11.90 Table 25 (p. 59).
 */
public final class ReplayCompleteMessage extends HeaderOnlyMessage {
    private static final byte MESSAGE_TYPE = 0x13;

    public ReplayCompleteMessage() {
        this((byte) 0, 0);
    }

    public ReplayCompleteMessage(byte matchingUnit, int sequenceNumber) {
        super(matchingUnit, sequenceNumber);
    }

    public ReplayCompleteMessage(byte[] data) {
        super(data, MESSAGE_TYPE);
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }
}
