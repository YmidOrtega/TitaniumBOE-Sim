package com.boe.simulator.protocol.message;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderEventEncoder;
import com.boe.simulator.server.session.BoeSessionState;

public record BoeV2EventEncoder(ReturnBitfields returnBitfields) implements OrderEventEncoder {
    public static final BoeV2EventEncoder NO_RETURN_FIELDS = new BoeV2EventEncoder(ReturnBitfields.empty());
    public static final byte SUB_LIQUIDITY_DONE_FOR_DAY = (byte) 'D';
    public static final byte SUB_LIQUIDITY_CARRIED = (byte) 'C';

    public BoeV2EventEncoder {
        if (returnBitfields == null) returnBitfields = ReturnBitfields.empty();
    }

    @Override
    public IntFunction<byte[]> executed(Order order, Trade trade, boolean aggressive) {
        OrderExecutedMessage msg = OrderExecutedMessage.fromTrade(trade, order, aggressive, returnBitfields);
        msg.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        return sequenced(msg::setSequenceNumber, msg::toBytes);
    }

    @Override
    public IntFunction<byte[]> cancelled(Order order, byte reason, byte subreason) {
        OrderCancelledMessage msg = OrderCancelledMessage.fromOrder(order, reason, OrderReturnFields.forOrder(order)
                .put(ReturnField.SUBREASON, subreason != 0 ? subreason : null)
                .select(returnBitfields, OrderCancelledMessage.MESSAGE_TYPE));
        msg.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        return sequenced(msg::setSequenceNumber, msg::toBytes);
    }

    @Override
    public IntFunction<byte[]> restated(Order order, byte reason) {
        OrderRestatedMessage msg = OrderRestatedMessage.fromOrder(order, reason, returnBitfields);
        msg.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        return sequenced(msg::setSequenceNumber, msg::toBytes);
    }

    @Override
    public IntFunction<byte[]> doneForDay(Order order) {
        return restatedAck(order, SUB_LIQUIDITY_DONE_FOR_DAY);
    }

    @Override
    public IntFunction<byte[]> carried(Order order) {
        return restatedAck(order, SUB_LIQUIDITY_CARRIED);
    }

    @Override
    public IntFunction<byte[]> tradeCancelledOrCorrected(Order order, Trade before, Trade after, boolean aggressive) {
        TradeCancelOrCorrectMessage msg = TradeCancelOrCorrectMessage.fromTrade(order, before, after, aggressive, returnBitfields);
        msg.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        return sequenced(msg::setSequenceNumber, msg::toBytes);
    }

    private IntFunction<byte[]> restatedAck(Order order, byte subLiquidityIndicator) {
        ReturnFields fields = OrderReturnFields.forOrder(order)
                .put(ReturnField.BASE_LIQUIDITY_INDICATOR, (byte) 'A')
                .put(ReturnField.SUB_LIQUIDITY_INDICATOR, subLiquidityIndicator)
                .select(returnBitfields, OrderAcknowledgmentMessage.MESSAGE_TYPE);
        return seq -> OrderAcknowledgmentMessage.fromOrder(order, BoeSessionState.MATCHING_UNIT, seq, fields).toBytes();
    }

    private static IntFunction<byte[]> sequenced(IntConsumer setSequence, Supplier<byte[]> encode) {
        return seq -> {
            setSequence.accept(seq);
            return encode.get();
        };
    }
}
