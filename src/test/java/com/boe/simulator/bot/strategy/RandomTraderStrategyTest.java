package com.boe.simulator.bot.strategy;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.boe.simulator.bot.BotConfig;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.OrderBook;
import com.boe.simulator.server.order.OrderManager;

class RandomTraderStrategyTest {

    @Test
    void onAnEmptyBook_onlyPassiveOrdersGoOut() {
        OrderManager orderManager = mock(OrderManager.class);
        MatchingEngine engine = mock(MatchingEngine.class);
        when(engine.getOrderBook("DIS")).thenReturn(Optional.of(mock(OrderBook.class)));
        RandomTraderStrategy trader = new RandomTraderStrategy(BotConfig.randomTrader("R1", Set.of("DIS"), "BOT1"));
        trader.initialize(orderManager, engine);

        for (int i = 0; i < 200; i++) trader.execute("DIS");

        int sent = mockingDetails(orderManager).getInvocations().size();
        assertTrue(sent > 0 && sent < 200, "Aggressive orders need a counterparty; got " + sent + " orders in 200 cycles");
    }
}
