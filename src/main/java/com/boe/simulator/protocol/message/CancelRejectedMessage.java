package com.boe.simulator.protocol.message;

import com.boe.simulator.protocol.types.BoeTime;
import java.nio.ByteBuffer;

/**
 * Cancel Rejected — Table 93 (p.138), spec v2.11.90
 * Unsequenced: MatchingUnit=0, SequenceNumber=0.
 *
 * Fixed layout (101 bytes minimum):
 *   [0]   StartOfMessage       2B
 *   [2]   MessageLength        2B
 *   [4]   MessageType          1B  = 0x2B
 *   [5]   MatchingUnit         1B  (0 — unsequenced)
 *   [6]   SequenceNumber       4B  (0 — unsequenced)
 *   [10]  TransactionTime      8B
 *   [18]  ClOrdID              20B Text (ClOrdID of the cancel that was rejected)
 *   [38]  CancelRejectReason   1B  Text
 *   [39]  Text                 60B Text
 *   [99]  ReservedInternal     1B
 *   [100] NumberOfReturnBitfields 1B
 *   [101] ReturnBitfield¹…ᴺ   NB
 *         Optional fields…
 */
public final class CancelRejectedMessage extends ApplicationMessage {
    public static final byte MESSAGE_TYPE = 0x2B;
    private static final int FIXED_SIZE = 101;

    // CancelRejectReason codes (Order Reason Codes p.213)
    public static final byte REASON_TOO_LATE_TO_CANCEL  = (byte) 'J';
    public static final byte REASON_RATE_THRESHOLD      = (byte) 'K';
    public static final byte REASON_ORDER_NOT_FOUND     = (byte) 'O';
    public static final byte REASON_UNFORESEEN          = (byte) 'Z';

    private long transactTime;
    private String clOrdID;
    private byte cancelRejectReason;
    private String text;

    private ReturnFields returnFields = new ReturnFields();

    public CancelRejectedMessage() {}

    public CancelRejectedMessage(String clOrdID, byte reason, String text) {
        this.clOrdID = clOrdID;
        this.cancelRejectReason = reason;
        this.text = text;
        this.transactTime = BoeTime.nowEpochNanos();
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }

    @Override
    public byte[] toBytes() {
        int totalSize = FIXED_SIZE - 1 + returnFields.encodedSize();

        ByteBuffer buf = BoeWire.header(totalSize, MESSAGE_TYPE, (byte) 0, 0);                   // SequenceNumber = 0 (unsequenced)
        buf.putLong(transactTime);
        BoeWire.putText(buf, clOrdID, 20);
        buf.put(cancelRejectReason);
        BoeWire.putText(buf, text, 60);
        buf.put((byte) 0x00);            // ReservedInternal
        returnFields.writeTo(buf);

        return buf.array();
    }

    public String getClOrdID() { return clOrdID; }
    public ReturnFields getReturnFields() { return returnFields; }

    public CancelRejectedMessage withReturnFields(ReturnFields returnFields) {
        this.returnFields = returnFields;
        return this;
    }
    public byte getCancelRejectReason() { return cancelRejectReason; }
    public String getText() { return text; }

    @Override
    public String toString() {
        return "CancelRejected{clOrdID='" + clOrdID + "', reason=" + (char) cancelRejectReason
                + ", text='" + text + "'}";
    }
}
