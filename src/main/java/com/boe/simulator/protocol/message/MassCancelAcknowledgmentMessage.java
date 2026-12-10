package com.boe.simulator.protocol.message;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import com.boe.simulator.protocol.types.BoeTime;

/**
 * Mass Cancel Acknowledgment — Table 110 (p.153), spec v2.11.90
 * Cboe→Member, unsequenced: MatchingUnit=0, SequenceNumber=0.
 *
 *   [0]   StartOfMessage        2B
 *   [2]   MessageLength         2B  (= 42)
 *   [4]   MessageType           1B  = 0x36
 *   [5]   MatchingUnit          1B  (0 — unsequenced)
 *   [6]   SequenceNumber        4B  (0 — unsequenced)
 *   [10]  TransactionTime       8B  DateTime
 *   [18]  MassCancelID          20B Text
 *   [38]  CancelledOrderCount   4B  Binary
 *   [42]  ReservedInternal      1B
 *   [43]  SourceMatchingUnit    1B  (0 unless MassCancelInst 2nd character = I)
 */
public final class MassCancelAcknowledgmentMessage extends ApplicationMessage {
    private static final byte MESSAGE_TYPE = 0x36;
    private static final int TOTAL_SIZE = 44;

    private final long transactTime;
    private final String massCancelId;
    private final int cancelledOrderCount;
    private final int sourceMatchingUnit;

    public MassCancelAcknowledgmentMessage(String massCancelId, int cancelledOrderCount) {
        this(massCancelId, cancelledOrderCount, 0);
    }

    public MassCancelAcknowledgmentMessage(String massCancelId, int cancelledOrderCount, int sourceMatchingUnit) {
        this(BoeTime.nowEpochNanos(), massCancelId, cancelledOrderCount, sourceMatchingUnit);
    }

    private MassCancelAcknowledgmentMessage(long transactTime, String massCancelId, int cancelledOrderCount, int sourceMatchingUnit) {
        this.transactTime = transactTime;
        this.massCancelId = massCancelId != null ? massCancelId : "";
        this.cancelledOrderCount = cancelledOrderCount;
        this.sourceMatchingUnit = sourceMatchingUnit;
    }

    public static MassCancelAcknowledgmentMessage fromBytes(byte[] data) {
        if (data == null || data.length < TOTAL_SIZE) throw new IllegalArgumentException("Mass Cancel Acknowledgment is shorter than 44 bytes");
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.get(4) != MESSAGE_TYPE) throw new IllegalArgumentException("Invalid message type: expected 0x36");
        long transactTime = buf.getLong(10);
        return new MassCancelAcknowledgmentMessage(transactTime, BoeWire.stripNul(data, 18, 20), buf.getInt(38), data[43] & 0xFF);
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }

    @Override
    public byte[] toBytes() {
        ByteBuffer buf = BoeWire.header(TOTAL_SIZE, MESSAGE_TYPE, (byte) 0, 0);
        buf.putLong(transactTime);
        BoeWire.putText(buf, massCancelId, 20);
        buf.putInt(cancelledOrderCount);
        buf.put((byte) 0);
        buf.put((byte) sourceMatchingUnit);
        return buf.array();
    }

    public String getMassCancelId() { return massCancelId; }
    public int getCancelledOrderCount() { return cancelledOrderCount; }
    public int getSourceMatchingUnit() { return sourceMatchingUnit; }
    public long getTransactTime() { return transactTime; }
}
