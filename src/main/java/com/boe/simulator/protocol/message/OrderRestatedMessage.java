package com.boe.simulator.protocol.message;

import com.boe.simulator.protocol.types.BoeTime;
import com.boe.simulator.server.order.Order;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Order Restated — Table 81 (p.126), spec v2.11.90
 * Sent when an order is asynchronously modified without an explicit Modify Order request.
 *
 * Fixed layout (49 bytes minimum):
 *   [0]   StartOfMessage       2B
 *   [2]   MessageLength        2B
 *   [4]   MessageType          1B  = 0x28
 *   [5]   MatchingUnit         1B
 *   [6]   SequenceNumber       4B
 *   [10]  TransactionTime      8B
 *   [18]  ClOrdID              20B Text
 *   [38]  OrderID              8B  Binary
 *   [46]  RestatementReason    1B  Alphanumeric
 *   [47]  ReservedInternal     1B
 *   [48]  NumberOfReturnBitfields 1B
 *   [49]  ReturnBitfield¹…ᴺ   NB
 *         Optional fields…
 *
 * RestatementReason values:
 *   E = Reduction of OrdQty due to Equity Leg Reject (C1 only)
 *   F = Represented on Floor (C1 only)
 *   L = Reload
 *   P = Price Sliding Reprice
 *   Q = Liquidity Updated
 *   R = Reroute
 *   S = Ship and Post (SWP)
 *   W = Wash
 */
public final class OrderRestatedMessage extends ApplicationMessage {
    public static final byte MESSAGE_TYPE = 0x28;
    private static final int FIXED_SIZE = 49;

    public static final byte REASON_RELOAD              = (byte) 'L';
    public static final byte REASON_PRICE_SLIDING       = (byte) 'P';
    public static final byte REASON_LIQUIDITY_UPDATED   = (byte) 'Q';
    public static final byte REASON_REROUTE             = (byte) 'R';
    public static final byte REASON_WASH                = (byte) 'W';

    private byte matchingUnit;
    private int sequenceNumber;

    private long transactTime;
    private String clOrdID;
    private long orderID;
    private byte restatementReason;

    private ReturnFields returnFields = new ReturnFields();

    public OrderRestatedMessage() {}

    public OrderRestatedMessage(String clOrdID, long orderID, byte restatementReason,
                                byte matchingUnit, int sequenceNumber) {
        this.clOrdID = clOrdID;
        this.orderID = orderID;
        this.restatementReason = restatementReason;
        this.matchingUnit = matchingUnit;
        this.sequenceNumber = sequenceNumber;
        this.transactTime = BoeTime.nowEpochNanos();
    }

    public static OrderRestatedMessage fromOrder(Order order, byte restatementReason, ReturnBitfields returnBitfields) {
        OrderRestatedMessage msg = new OrderRestatedMessage(order.getClOrdID(), order.getOrderID(), restatementReason, (byte) 0, 0);
        msg.returnFields = OrderReturnFields.forOrder(order).select(returnBitfields, MESSAGE_TYPE);
        return msg;
    }

    public static OrderRestatedMessage fromBytes(byte[] data) {
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        OrderRestatedMessage msg = new OrderRestatedMessage();
        msg.matchingUnit = buf.get(5);
        msg.sequenceNumber = buf.getInt(6);
        buf.position(10);
        msg.transactTime = buf.getLong();
        msg.clOrdID = BoeWire.readText(buf, 20);
        msg.orderID = buf.getLong();
        msg.restatementReason = buf.get();
        buf.get(); // ReservedInternal
        msg.returnFields = ReturnFields.readFrom(buf);
        return msg;
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }

    @Override
    public byte[] toBytes() {
        int totalSize = FIXED_SIZE - 1 + returnFields.encodedSize();

        ByteBuffer buf = BoeWire.header(totalSize, MESSAGE_TYPE, matchingUnit, sequenceNumber);
        buf.putLong(transactTime);
        BoeWire.putText(buf, clOrdID, 20);
        buf.putLong(orderID);
        buf.put(restatementReason);
        buf.put((byte) 0x00);              // ReservedInternal
        returnFields.writeTo(buf);

        return buf.array();
    }

    public void setMatchingUnit(byte matchingUnit) { this.matchingUnit = matchingUnit; }
    public void setSequenceNumber(int sequenceNumber) { this.sequenceNumber = sequenceNumber; }
    public String getClOrdID() { return clOrdID; }
    public ReturnFields getReturnFields() { return returnFields; }

    public OrderRestatedMessage withReturnFields(ReturnFields returnFields) {
        this.returnFields = returnFields;
        return this;
    }
    public long getOrderID() { return orderID; }
    public byte getRestatementReason() { return restatementReason; }

    @Override
    public String toString() {
        return "OrderRestated{clOrdID='" + clOrdID + "', orderID=" + orderID
                + ", reason=" + (char) restatementReason + '}';
    }
}
