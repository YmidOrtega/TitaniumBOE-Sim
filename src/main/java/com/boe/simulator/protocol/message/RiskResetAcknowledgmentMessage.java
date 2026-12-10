package com.boe.simulator.protocol.message;

import java.nio.ByteBuffer;

/**
 * Reset Risk Acknowledgment — Table 108 (p.152), spec v2.11.90
 * Cboe→Member, unsequenced. Fixed size: 27 bytes (MessageLength 25).
 *
 *   [0]   StartOfMessage    2B
 *   [2]   MessageLength     2B
 *   [4]   MessageType       1B  = 0x57
 *   [5]   MatchingUnit      1B  (0)
 *   [6]   SequenceNumber    4B  (0)
 *   [10]  RiskStatusID      16B Text
 *   [26]  RiskResetResult   1B  Text
 */
public final class RiskResetAcknowledgmentMessage extends ApplicationMessage {
    public static final byte MESSAGE_TYPE = 0x57;
    private static final int SIZE = 27;

    public static final byte RESULT_IGNORED = (byte) ' ';
    public static final byte RESULT_AUTOMATIC_RESETS_DISABLED = (byte) 'D';
    public static final byte RESULT_EMPTY_RESET = (byte) 'E';
    public static final byte RESULT_INVALID_MATCHING_UNIT = (byte) 'M';
    public static final byte RESULT_INVALID_RISK_ROOT = (byte) 'U';
    public static final byte RESULT_SUCCESS = (byte) 'Y';
    public static final byte RESULT_INVALID_CLEARING_FIRM = (byte) 'c';
    public static final byte RESULT_IN_REPLAY = (byte) 'y';

    private final String riskStatusID;
    private final byte riskResetResult;

    public RiskResetAcknowledgmentMessage(String riskStatusID, byte riskResetResult) {
        this.riskStatusID = riskStatusID != null ? riskStatusID : "";
        this.riskResetResult = riskResetResult;
    }

    public static RiskResetAcknowledgmentMessage fromBytes(byte[] data) {
        if (data == null || data.length < SIZE) throw new IllegalArgumentException("Reset Risk Acknowledgment is shorter than 27 bytes");
        return new RiskResetAcknowledgmentMessage(BoeWire.stripNul(data, 10, 16), data[26]);
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }

    @Override
    public byte[] toBytes() {
        ByteBuffer buf = BoeWire.header(SIZE, MESSAGE_TYPE, (byte) 0, 0);
        BoeWire.putText(buf, riskStatusID, 16);
        buf.put(riskResetResult);
        return buf.array();
    }

    public String getRiskStatusID() { return riskStatusID; }
    public byte getRiskResetResult() { return riskResetResult; }
}
