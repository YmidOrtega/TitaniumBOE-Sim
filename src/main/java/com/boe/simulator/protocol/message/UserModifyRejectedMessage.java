package com.boe.simulator.protocol.message;

import com.boe.simulator.protocol.types.BoeTime;
import java.nio.ByteBuffer;

/**
 * User Modify Rejected — Table 85 (p.130), spec v2.11.90
 * Unsequenced: MatchingUnit=0, SequenceNumber=0.
 *
 * Fixed layout (101 bytes minimum):
 *   [0]   StartOfMessage       2B
 *   [2]   MessageLength        2B
 *   [4]   MessageType          1B  = 0x29
 *   [5]   MatchingUnit         1B  (0 — unsequenced)
 *   [6]   SequenceNumber       4B  (0 — unsequenced)
 *   [10]  TransactionTime      8B
 *   [18]  ClOrdID              20B Text (ClOrdID of the modify request)
 *   [38]  ModifyRejectReason   1B  Text
 *   [39]  Text                 60B Text
 *   [99]  ReservedInternal     1B
 *   [100] NumberOfReturnBitfields 1B
 *   [101] ReturnBitfield¹…ᴺ   NB
 *         Optional fields…
 */
public final class UserModifyRejectedMessage extends ApplicationMessage {
    public static final byte MESSAGE_TYPE = 0x29;
    private static final int FIXED_SIZE = 101;

    // ModifyRejectReason codes (Order Reason Codes p.213)
    public static final byte REASON_TOO_LATE_TO_CANCEL  = (byte) 'J';
    public static final byte REASON_PENDING_FILL        = (byte) 'P';
    public static final byte REASON_NOT_FOUND           = (byte) 'O';
    public static final byte REASON_DUPLICATE_CLORDID   = (byte) 'D';
    public static final byte REASON_ORDER_SIZE_EXCEEDED = (byte) 'M';
    public static final byte REASON_RATE_THRESHOLD      = (byte) 'K';
    public static final byte REASON_RECEIVED_DURING_REPLAY = (byte) 'y';
    public static final byte REASON_UNFORESEEN          = (byte) 'Z';

    private long transactTime;
    private String clOrdID;
    private byte modifyRejectReason;
    private String text;

    private ReturnFields returnFields = new ReturnFields();

    public UserModifyRejectedMessage() {}

    public UserModifyRejectedMessage(String clOrdID, byte reason, String text) {
        this.clOrdID = clOrdID;
        this.modifyRejectReason = reason;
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
        buf.put(modifyRejectReason);
        BoeWire.putText(buf, text, 60);
        buf.put((byte) 0x00);            // ReservedInternal
        returnFields.writeTo(buf);

        return buf.array();
    }

    public String getClOrdID() { return clOrdID; }
    public ReturnFields getReturnFields() { return returnFields; }

    public UserModifyRejectedMessage withReturnFields(ReturnFields returnFields) {
        this.returnFields = returnFields;
        return this;
    }
    public byte getModifyRejectReason() { return modifyRejectReason; }
    public String getText() { return text; }

    @Override
    public String toString() {
        return "UserModifyRejected{clOrdID='" + clOrdID + "', reason=" + (char) modifyRejectReason
                + ", text='" + text + "'}";
    }
}
