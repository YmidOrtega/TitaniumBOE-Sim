package com.boe.simulator.protocol.message;

import com.boe.simulator.protocol.types.BoeTime;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Order Rejected — Table 73 (p.119), spec v2.11.90
 * Unsequenced: MatchingUnit=0, SequenceNumber=0.
 *
 * Fixed layout (101 bytes minimum):
 *   [0]   StartOfMessage       2B
 *   [2]   MessageLength        2B
 *   [4]   MessageType          1B  = 0x26
 *   [5]   MatchingUnit         1B  (0 — unsequenced)
 *   [6]   SequenceNumber       4B  (0 — unsequenced)
 *   [10]  TransactionTime      8B
 *   [18]  ClOrdID              20B Text
 *   [38]  OrderRejectReason    1B  Text
 *   [39]  Text                 60B Text
 *   [99]  ReservedInternal     1B
 *   [100] NumberOfReturnBitfields 1B
 *   [101] ReturnBitfield¹…ᴺ   NB
 *         Optional fields…
 */
public final class OrderRejectedMessage extends ApplicationMessage {
    public static final byte MESSAGE_TYPE = 0x26;
    private static final int FIXED_SIZE = 101; // before bitfields/optional

    // Reject reason codes (Order Reason Codes p.213)
    public static final byte REASON_DUPLICATE_CLORDID          = (byte) 'D';
    public static final byte REASON_RATE_THRESHOLD             = (byte) 'K';
    public static final byte REASON_ORDER_SIZE_EXCEEDED        = (byte) 'M';
    public static final byte REASON_SYMBOL_NOT_SUPPORTED       = (byte) 'Y';
    public static final byte REASON_MAX_OPEN_ORDERS_EXCEEDED   = (byte) 'o';
    public static final byte REASON_RECEIVED_DURING_REPLAY     = (byte) 'y';
    public static final byte REASON_UNFORESEEN                 = (byte) 'Z';

    // Header (unsequenced — always 0)
    private byte matchingUnit;
    private int sequenceNumber;

    // Required fields
    private long transactTime;
    private String clOrdID;
    private byte orderRejectReason;
    private String text;

    // Bitfields (no optional fields by default)
    private ReturnFields returnFields = new ReturnFields();

    public OrderRejectedMessage() {}

    public OrderRejectedMessage(String clOrdID, byte reason, String text) {
        this.clOrdID = clOrdID;
        this.orderRejectReason = reason;
        this.text = text;
        this.transactTime = BoeTime.nowEpochNanos();
        this.matchingUnit = 0;
        this.sequenceNumber = 0;
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }

    @Override
    public byte[] toBytes() {
        int totalSize = FIXED_SIZE - 1 + returnFields.encodedSize();

        ByteBuffer buf = BoeWire.header(totalSize, MESSAGE_TYPE, matchingUnit, sequenceNumber);
        buf.putLong(transactTime);
        BoeWire.putText(buf, clOrdID, 20);
        buf.put(orderRejectReason);
        BoeWire.putText(buf, text, 60);
        buf.put((byte) 0x00);              // ReservedInternal
        returnFields.writeTo(buf);

        return buf.array();
    }

    public static OrderRejectedMessage fromBytes(byte[] data) {
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        OrderRejectedMessage msg = new OrderRejectedMessage();

        buf.position(10);
        msg.transactTime = buf.getLong();

        msg.clOrdID = BoeWire.readText(buf, 20);

        msg.orderRejectReason = buf.get();

        msg.text = BoeWire.readText(buf, 60);

        if (buf.remaining() >= 2) {
            buf.get(); // ReservedInternal
            msg.returnFields = ReturnFields.readFrom(buf);
        }

        return msg;
    }

    public void setMatchingUnit(byte matchingUnit) { this.matchingUnit = matchingUnit; }
    public void setSequenceNumber(int sequenceNumber) { this.sequenceNumber = sequenceNumber; }

    public String getClOrdID() { return clOrdID; }
    public ReturnFields getReturnFields() { return returnFields; }

    public OrderRejectedMessage withReturnFields(ReturnFields returnFields) {
        this.returnFields = returnFields;
        return this;
    }
    public byte getOrderRejectReason() { return orderRejectReason; }
    public String getText() { return text; }

    @Override
    public String toString() {
        return "OrderRejected{clOrdID='" + clOrdID + "', reason=" + (char) orderRejectReason
                + ", text='" + text + "'}";
    }
}
