package com.boe.simulator.server.order;

import java.util.function.IntFunction;

import com.boe.simulator.server.matching.Trade;

public interface OrderEventEncoder {
    IntFunction<byte[]> executed(Order order, Trade trade, boolean aggressive);
    IntFunction<byte[]> cancelled(Order order, byte reason, byte subreason);
    IntFunction<byte[]> restated(Order order, byte reason);
    IntFunction<byte[]> doneForDay(Order order);
    IntFunction<byte[]> carried(Order order);
    IntFunction<byte[]> tradeCancelledOrCorrected(Order order, Trade before, Trade after, boolean aggressive);
}
