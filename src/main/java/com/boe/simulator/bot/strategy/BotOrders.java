package com.boe.simulator.bot.strategy;

import java.math.BigDecimal;

import com.boe.simulator.protocol.message.NewOrderMessage;
import com.boe.simulator.protocol.types.Capacity;
import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.protocol.types.TimeInForce;

final class BotOrders {

    private BotOrders() {}

    static NewOrderMessage limit(String clOrdID, String symbol, Side side, int qty, BigDecimal price,
                                 TimeInForce timeInForce, Capacity capacity) {
        NewOrderMessage msg = new NewOrderMessage();
        msg.setClOrdID(clOrdID);
        msg.setSide(side.wireValue());
        msg.setOrderQty(qty);
        msg.setPrice(price);
        msg.setSymbol(symbol);
        msg.setOrdType(OrdType.LIMIT.wireValue());
        msg.setTimeInForce(timeInForce.wireValue());
        msg.setCapacity(capacity.wireValue());
        return msg;
    }
}
