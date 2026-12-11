package com.boe.simulator.protocol.v3;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;

import java.math.BigDecimal;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;

import com.boe.simulator.protocol.types.BoeTime;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderEventEncoder;
import com.boe.simulator.server.session.BoeSessionState;

public final class V3Orders implements OrderEventEncoder {
    public static final byte LIQUIDITY_ADDED = 'A';
    public static final byte LIQUIDITY_REMOVED = 'R';

    private final IntSupplier inFlight;

    public V3Orders(IntSupplier inFlight) {
        this.inFlight = inFlight;
    }

    public V3Message response(V3Layout layout) {
        V3Message message = V3Message.create(layout);
        if (layout.has(IN_FLIGHT)) message.binary(IN_FLIGHT, inFlight.getAsInt());
        if (layout.has(TRANSACTION_TIME)) message.binary(TRANSACTION_TIME, BoeTime.nowEpochNanos());
        return message;
    }

    public IntFunction<byte[]> acknowledged(Order order, long receivedAt) {
        V3Message ack = withOrder(response(ORDER_ACKNOWLEDGEMENT), order).binary(REQUEST_RECEIVED_TIME, receivedAt);
        return sequenced(ack);
    }

    public IntFunction<byte[]> modified(Order order, String origClOrdID, long receivedAt) {
        V3Message modified = withOrder(response(ORDER_MODIFIED), order)
                .text(ORIG_CL_ORD_ID, origClOrdID)
                .binary(REQUEST_RECEIVED_TIME, receivedAt);
        return sequenced(modified);
    }

    public IntFunction<byte[]> cancelled(Order order, byte reason, byte subreason, long receivedAt) {
        V3Message cancelled = withOrder(response(ORDER_CANCELLED), order)
                .character(CANCEL_REASON, reason)
                .character(CANCEL_SUB_REASON, subreason)
                .binary(REQUEST_RECEIVED_TIME, receivedAt);
        return sequenced(cancelled);
    }

    @Override
    public IntFunction<byte[]> cancelled(Order order, byte reason, byte subreason) {
        return cancelled(order, reason, subreason, 0);
    }

    @Override
    public IntFunction<byte[]> executed(Order order, Trade trade, boolean aggressive) {
        V3Message execution = withOrder(response(ORDER_EXECUTION), order)
                .binary(TRANSACTION_TIME, BoeTime.toEpochNanos(trade.getExecutionTime()))
                .binary(EXEC_ID, trade.getTradeId())
                .binary(LAST_SHARES, trade.getQuantity())
                .price(LAST_PX, trade.getPrice())
                .character(BASE_LIQUIDITY_INDICATOR, aggressive ? LIQUIDITY_REMOVED : LIQUIDITY_ADDED)
                .binary(TRADE_DATE, BoeTime.toYyyymmdd(trade.getExecutionTime()));
        return sequenced(execution);
    }

    @Override
    public IntFunction<byte[]> restated(Order order, byte reason) {
        return sequenced(withOrder(response(ORDER_RESTATED), order).character(ORDER_RESTATEMENT_REASON, reason));
    }

    @Override
    public IntFunction<byte[]> doneForDay(Order order) {
        return sequenced(withOrder(response(DONE_FOR_DAY), order));
    }

    @Override
    public IntFunction<byte[]> carried(Order order) {
        return sequenced(withOrder(response(CARRIED_RESTATEMENT), order));
    }

    @Override
    public IntFunction<byte[]> tradeCancelledOrCorrected(Order order, Trade before, Trade after, boolean aggressive) {
        V3Message message = withOrder(response(TRADE_CANCEL_CORRECT), order)
                .binary(EXEC_REF_ID, before.getTradeId())
                .character(BASE_LIQUIDITY_INDICATOR, aggressive ? LIQUIDITY_REMOVED : LIQUIDITY_ADDED)
                .binary(LAST_SHARES, before.getQuantity())
                .price(LAST_PX, before.getPrice())
                .binary(ORIG_TIME, BoeTime.toEpochNanos(before.getExecutionTime()));
        if (!after.isBusted()) message.price(CORRECTED_PRICE, after.getPrice()).binary(CORRECTED_SIZE, after.getQuantity());
        return sequenced(message);
    }

    static V3Message withOrder(V3Message m, Order o) {
        boolean booked = o.getState().isActive() && o.getLeavesQty() > 0 && o.getPrice() != null;
        text(m, CL_ORD_ID, o.getClOrdID());
        binary(m, ORDER_ID, o.getOrderID());
        character(m, SIDE, o.getSide().wireValue());
        price(m, PRICE, o.getPrice());
        text(m, SYMBOL, o.getSymbol());
        text(m, CLEARING_FIRM, o.getClearingFirm());
        text(m, CLEARING_ACCOUNT, o.getClearingAccount());
        text(m, ACCOUNT, o.getAccount());
        binary(m, ORDER_QTY, o.getEffectiveOrderQty());
        binary(m, LEAVES_QTY, o.getLeavesQty());
        binary(m, CUM_QTY, o.getCumQty());
        price(m, DISPLAY_PRICE, booked ? o.getPrice() : null);
        price(m, WORKING_PRICE, booked ? o.getPrice() : null);
        character(m, ORD_TYPE, o.getOrdType().wireValue());
        character(m, TIME_IN_FORCE, o.getTimeInForce().wireValue());
        binary(m, MIN_QTY, o.getMinQty());
        binary(m, MAX_FLOOR, o.getMaxFloor());
        price(m, STOP_PX, o.getStopPx());
        binary(m, EXPIRE_TIME, o.getExpireTime());
        if (o.getCapacity() != null) character(m, CAPACITY, o.getCapacity().wireValue());
        if (o.getMaturityDate() != null) binary(m, MATURITY_DATE, BoeTime.toYyyymmdd(o.getMaturityDate()));
        price(m, STRIKE_PRICE, o.getStrikePrice());
        if (o.getPutOrCall() != null) character(m, PUT_OR_CALL, o.getPutOrCall().wireValue());
        if (o.getOpenClose() != null) character(m, OPEN_CLOSE, o.getOpenClose().wireValue());
        if (o.getRoutingInst() != null) character(m, ROUTING_INST, o.getRoutingInst().wireValue());
        if (o.getPreventMatch() != null && m.layout().has(PREVENT_MATCH)) {
            m.text(PREVENT_MATCH, new String(o.getPreventMatch().toBytes(), java.nio.charset.StandardCharsets.US_ASCII).replaceAll("\0+$", ""));
        }
        return m;
    }

    private static IntFunction<byte[]> sequenced(V3Message message) {
        message.matchingUnit(BoeSessionState.MATCHING_UNIT);
        return seq -> message.sequenceNumber(seq).toBytes();
    }

    private static void text(V3Message m, V3Field field, String value) {
        if (value != null && m.layout().has(field)) m.text(field, value);
    }

    private static void binary(V3Message m, V3Field field, long value) {
        if (m.layout().has(field)) m.binary(field, value);
    }

    private static void character(V3Message m, V3Field field, byte value) {
        if (m.layout().has(field)) m.character(field, value);
    }

    private static void price(V3Message m, V3Field field, BigDecimal value) {
        if (value != null && m.layout().has(field)) m.price(field, value);
    }
}
