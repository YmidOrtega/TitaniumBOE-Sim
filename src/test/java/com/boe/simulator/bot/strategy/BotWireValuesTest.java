package com.boe.simulator.bot.strategy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.boe.simulator.bot.BotConfig;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.OrderBook;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.request.NewOrderRequest;

class BotWireValuesTest {

    private static final String SYMBOL = "DIS";

    @Test
    void marketMaker_sendsAsciiSideOrdTypeAndTimeInForce() {
        assertAscii(new MarketMakerStrategy(BotConfig.marketMaker("MM1", Set.of(SYMBOL), "BOT-MM")), Set.of((byte) '0', (byte) '3'));
    }

    @Test
    void randomTrader_sendsAsciiSideOrdTypeAndTimeInForce() {
        assertAscii(new RandomTraderStrategy(BotConfig.randomTrader("R1", Set.of(SYMBOL), "BOT-RAND")), Set.of((byte) '0'));
    }

    @Test
    void trendFollower_sendsAsciiSideOrdTypeAndTimeInForce() {
        TradingStrategy trend = new TrendFollowerStrategy(
                BotConfig.trendFollower("T1", Set.of(SYMBOL), "BOT-TREND"), mock(TradeRepository.class));
        assertAscii(trend, Set.of((byte) '0'));
    }

    private static void assertAscii(TradingStrategy strategy, Set<Byte> allowedTimeInForce) {
        OrderBook book = mock(OrderBook.class);
        when(book.getBestBid()).thenReturn(new BigDecimal("99.00"));
        when(book.getBestAsk()).thenReturn(new BigDecimal("101.00"));
        when(book.getTotalBidQuantity()).thenReturn(500);
        when(book.getTotalAskQuantity()).thenReturn(100);
        MatchingEngine engine = mock(MatchingEngine.class);
        when(engine.getOrderBook(SYMBOL)).thenReturn(Optional.of(book));
        OrderManager orderManager = mock(OrderManager.class);

        strategy.initialize(orderManager, engine);
        for (int i = 0; i < 50; i++) strategy.execute(SYMBOL);

        ArgumentCaptor<NewOrderRequest> sent = ArgumentCaptor.forClass(NewOrderRequest.class);
        verify(orderManager, atLeastOnce()).processNewOrder(sent.capture(), anyString());
        List<NewOrderRequest> orders = sent.getAllValues();
        assertFalse(orders.isEmpty());
        for (NewOrderRequest order : orders) {
            assertTrue(order.getSide() == '1' || order.getSide() == '2', "Side 0x" + Integer.toHexString(order.getSide()));
            assertEquals('2', order.getOrdType(), "OrdType 0x" + Integer.toHexString(order.getOrdType()));
            assertTrue(allowedTimeInForce.contains(order.getTimeInForce()), "TimeInForce 0x" + Integer.toHexString(order.getTimeInForce()));
        }
    }
}
