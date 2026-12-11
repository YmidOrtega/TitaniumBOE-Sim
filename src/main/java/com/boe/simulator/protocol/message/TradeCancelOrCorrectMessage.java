package com.boe.simulator.protocol.message;

import com.boe.simulator.protocol.types.BinaryPrice;
import com.boe.simulator.protocol.types.BoeTime;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;

import java.math.BigDecimal;
import java.nio.ByteBuffer;

/**
 * Trade Cancel or Correct — Table 104 (p.148), spec v2.11.90
 * Used to relay a trade which has been cancelled (busted) or corrected.
 *
 * Fixed layout (93 bytes before NumberOfReturnBitfields):
 *   [0]   StartOfMessage       2B
 *   [2]   MessageLength        2B
 *   [4]   MessageType          1B  = 0x2D
 *   [5]   MatchingUnit         1B
 *   [6]   SequenceNumber       4B
 *   [10]  TransactionTime      8B
 *   [18]  ClOrdID              20B Text
 *   [38]  OrderID              8B  Binary
 *   [46]  ExecRefID            8B  Binary (ExecID of the fill being cancelled/corrected)
 *   [54]  Side                 1B  Alphanumeric ('1'=Buy, '2'=Sell)
 *   [55]  BaseLiquidityIndicator 1B Alphanumeric
 *   [56]  ClearingFirm         4B  Alpha
 *   [60]  ClearingAccount      4B  Text
 *   [64]  LastShares           4B  Binary
 *   [68]  LastPx               8B  Binary Price
 *   [76]  CorrectedPrice       8B  Binary Price (0 for cancel/bust)
 *   [84]  OrigTime             8B  DateTime
 *   [92]  ReservedInternal     1B
 *   [93]  NumberOfReturnBitfields 1B
 *   [94]  ReturnBitfield¹…ᴺ   NB
 *         Optional fields…
 */
public final class TradeCancelOrCorrectMessage extends ApplicationMessage {
    public static final byte MESSAGE_TYPE = 0x2D;
    private static final int FIXED_SIZE = 93;

    private byte matchingUnit;
    private int sequenceNumber;

    private long transactTime;
    private String clOrdID;
    private long orderID;
    private long execRefID;
    private byte side;
    private byte baseLiquidityIndicator;
    private String clearingFirm;
    private String clearingAccount;
    private int lastShares;
    private BigDecimal lastPx;
    private BigDecimal correctedPrice;
    private long origTime;
    private ReturnFields returnFields = new ReturnFields();

    private TradeCancelOrCorrectMessage() {}

    /** {@code before} is the trade as the member last saw it; a busted {@code after} sends 0 as the corrected values. */
    public static TradeCancelOrCorrectMessage fromTrade(Order order, Trade before, Trade after, boolean aggressive,
                                                        ReturnBitfields returnBitfields) {
        TradeCancelOrCorrectMessage msg = new TradeCancelOrCorrectMessage();
        msg.transactTime = BoeTime.nowEpochNanos();
        msg.clOrdID = order.getClOrdID();
        msg.orderID = order.getOrderID();
        msg.execRefID = before.getTradeId();
        msg.side = order.getSide().wireValue();
        msg.baseLiquidityIndicator = aggressive ? OrderExecutedMessage.LIQUIDITY_REMOVED : OrderExecutedMessage.LIQUIDITY_ADDED;
        msg.clearingFirm = order.getClearingFirm();
        msg.clearingAccount = order.getClearingAccount();
        msg.lastShares = before.getQuantity();
        msg.lastPx = before.getPrice();
        msg.correctedPrice = after.isBusted() ? BigDecimal.ZERO : after.getPrice();
        msg.origTime = BoeTime.toEpochNanos(before.getExecutionTime());
        msg.returnFields = OrderReturnFields.forOrder(order)
                .put(ReturnField.CORRECTED_SIZE, after.isBusted() ? 0 : after.getQuantity())
                .select(returnBitfields, MESSAGE_TYPE);
        return msg;
    }

    @Override
    public byte getMessageType() { return MESSAGE_TYPE; }

    @Override
    public byte[] toBytes() {
        int totalSize = FIXED_SIZE + returnFields.encodedSize();

        ByteBuffer buf = BoeWire.orderHeader(totalSize, MESSAGE_TYPE, matchingUnit, sequenceNumber, transactTime, clOrdID);
        buf.putLong(orderID);
        buf.putLong(execRefID);
        buf.put(side);
        buf.put(baseLiquidityIndicator);
        BoeWire.putText(buf, clearingFirm, 4);
        BoeWire.putText(buf, clearingAccount, 4);
        buf.putInt(lastShares);
        BinaryPrice.fromPrice(lastPx).putInto(buf);
        BinaryPrice.fromPrice(correctedPrice).putInto(buf);
        buf.putLong(origTime);
        buf.put((byte) 0x00);              // ReservedInternal
        returnFields.writeTo(buf);

        return buf.array();
    }

    public void setMatchingUnit(byte matchingUnit) { this.matchingUnit = matchingUnit; }
    public void setSequenceNumber(int sequenceNumber) { this.sequenceNumber = sequenceNumber; }
    public String getClOrdID() { return clOrdID; }
    public long getOrderID() { return orderID; }
    public long getExecRefID() { return execRefID; }
    public int getLastShares() { return lastShares; }
    public BigDecimal getLastPx() { return lastPx; }
    public BigDecimal getCorrectedPrice() { return correctedPrice; }
    public ReturnFields getReturnFields() { return returnFields; }

    @Override
    public String toString() {
        return "TradeCancelOrCorrect{clOrdID='" + clOrdID + "', orderID=" + orderID
                + ", execRefID=" + execRefID + ", lastShares=" + lastShares
                + ", lastPx=" + lastPx + ", correctedPrice=" + correctedPrice + '}';
    }
}
