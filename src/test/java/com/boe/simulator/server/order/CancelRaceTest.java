package com.boe.simulator.server.order;

import com.boe.simulator.protocol.message.NewOrderMessage;
import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.OrderReason;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.session.ClientSession;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A member's cancel or modify against a fill of the same order: exactly one wins, and the answer says which. */
class CancelRaceTest {
    private static final int ROUNDS = 20_000;

    private final OrderRepository orders = mock(OrderRepository.class, withSettings().stubOnly());
    private final TradeRepository trades = mock(TradeRepository.class, withSettings().stubOnly());
    private final MatchingEngine engine = new MatchingEngine(orders, trades);
    private final OrderManager manager = new OrderManager(orders, new OrderValidator(), engine);

    private interface Contender {
        OrderManager.CancelResponse against(String clOrdID);
    }

    private static NewOrderMessage order(String clOrdID, char side) {
        NewOrderMessage msg = new NewOrderMessage();
        msg.setClOrdID(clOrdID);
        msg.setSide((byte) side);
        msg.setOrderQty(10);
        msg.setSymbol("AAPL");
        msg.setPrice(new BigDecimal("50.00"));
        msg.setOrdType((byte) '2');
        msg.setCapacity((byte) 'C');
        return msg;
    }

    /** Each round, one thread buys what the other is cancelling. */
    private void race(Contender contender) throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        int cancelled = 0;
        try (ExecutorService buyer = Executors.newSingleThreadExecutor()) {
            for (int i = 0; i < ROUNDS; i++) {
                String sell = "S" + i;
                String buy = "B" + i;
                assertTrue(manager.processNewOrder(order(sell, '2'), "SELL").isAcknowledged());
                Order resting = manager.findByClOrdID(sell).orElseThrow();
                Future<?> bought = buyer.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return manager.processNewOrder(order(buy, '1'), "BUYR");
                });
                start.await(5, TimeUnit.SECONDS);
                boolean won = contender.against(sell).isCancelled();
                bought.get(5, TimeUnit.SECONDS);

                assertEquals(won ? OrderState.CANCELLED : OrderState.FILLED, resting.getState(), "Round " + i);
                assertEquals(won ? 0 : 10, resting.getCumQty(), "Round " + i);
                assertTrue(manager.findByClOrdID(sell).isEmpty(), "Round " + i);
                if (won) {
                    cancelled++;
                    assertTrue(manager.processCancelOrder(buy, "BUYR").isCancelled(), "The buy rests, round " + i);
                }
            }
        }
        assertTrue(cancelled > 0 && cancelled < ROUNDS, "Both outcomes were exercised: " + cancelled);
    }

    @Test
    void anAcceptedCancel_neverTrades() throws Exception {
        race(clOrdID -> manager.processCancelOrder(clOrdID, "SELL"));
    }

    @Test
    void anOrderCancelledBeforeMatching_neverTrades() {
        assertTrue(manager.processNewOrder(order("S", '2'), "SELL").isAcknowledged());
        Order late = Order.builder().clOrdID("B").orderID(999).username("BUYR").symbol("AAPL").orderQty(10)
                .side(Side.BUY).price(new BigDecimal("50.00"))
                .ordType(OrdType.LIMIT).build();
        late.acknowledge();
        late.cancel();

        assertTrue(engine.processOrder(late).isEmpty());

        assertEquals(0, late.getCumQty());
        assertEquals(1, engine.getOrderBook("AAPL").orElseThrow().size());
    }

    @Test
    void aModifyThatLosesToAFill_isTooLate_andFreesItsClOrdID() {
        ClientSession session = mock(ClientSession.class);
        when(session.getUsername()).thenReturn("SELL");
        when(session.getSessionSubID()).thenReturn("S1");
        when(session.isAuthenticated()).thenReturn(true);
        MatchingEngine filledFirst = spy(engine);
        OrderManager raced = new OrderManager(orders, new OrderValidator(), filledFirst);
        assertTrue(raced.processNewOrder(order("S", '2'), session).isAcknowledged());
        doAnswer(call -> {
            raced.processNewOrder(order("B", '1'), "BUYR");
            return call.callRealMethod();
        }).when(filledFirst).modifyOrder(any(), any(), any(), any(), anyInt(), any(), any());
        OrderManager.ModifyResponse response =
                raced.processModifyOrder(OrderManagerTest.modify("S2", "S", 20, "51.00", (byte) '2', (byte) 0), session);

        assertTrue(response.isRejected());
        assertEquals(OrderReason.TOO_LATE_TO_CANCEL, response.getRejectReason());
        assertTrue(raced.findByClOrdID("S").isEmpty());
        assertTrue(raced.findByClOrdID("S2").isEmpty());
    }
}
