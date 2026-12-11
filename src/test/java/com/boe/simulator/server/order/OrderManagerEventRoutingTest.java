package com.boe.simulator.server.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.connection.ClientConnectionHandler;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.order.request.NewOrderRequest;
import com.boe.simulator.server.session.BoeDialect;
import com.boe.simulator.server.session.BoeSessionState;
import com.boe.simulator.server.session.ClientSession;
import com.boe.simulator.server.session.ClientSessionManager;

class OrderManagerEventRoutingTest {

    private final List<String> events = new ArrayList<>();
    private OrderManager orderManager;
    private BoeSessionState state;
    private ClientSession session;
    private ClientSessionManager sessionManager;

    private final OrderEventEncoder recording = new OrderEventEncoder() {
        @Override
        public IntFunction<byte[]> executed(Order order, Trade trade, boolean aggressive) {
            return record("EXECUTED " + order.getClOrdID() + " " + trade.getQuantity() + (aggressive ? " aggressive" : " passive"));
        }

        @Override
        public IntFunction<byte[]> cancelled(Order order, byte reason, byte subreason) {
            return record("CANCELLED " + order.getClOrdID() + " " + (char) reason);
        }

        @Override
        public IntFunction<byte[]> restated(Order order, byte reason) {
            return record("RESTATED " + order.getClOrdID() + " " + (char) reason);
        }

        @Override
        public IntFunction<byte[]> doneForDay(Order order) {
            return record("DONE_FOR_DAY " + order.getClOrdID());
        }

        @Override
        public IntFunction<byte[]> carried(Order order) {
            return record("CARRIED " + order.getClOrdID());
        }

        @Override
        public IntFunction<byte[]> tradeCancelledOrCorrected(Order order, Trade before, Trade after, boolean aggressive) {
            return record((after.isBusted() ? "BUSTED " : "CORRECTED ") + order.getClOrdID() + " " + after.getQuantity()
                    + "@" + after.getPrice().toPlainString() + (aggressive ? " aggressive" : " passive"));
        }
    };

    private IntFunction<byte[]> record(String event) {
        events.add(event);
        return seq -> (seq + " " + event).getBytes(StandardCharsets.US_ASCII);
    }

    @BeforeEach
    void setUp() {
        MatchingEngine engine = new MatchingEngine(mock(OrderRepository.class), mock(TradeRepository.class));
        orderManager = new OrderManager(mock(OrderRepository.class), new OrderValidator(), engine);

        sessionManager = new ClientSessionManager();
        session = mock(ClientSession.class);
        lenient().when(session.getUsername()).thenReturn("u1");
        lenient().when(session.getBoeSessionKey()).thenReturn("V2/u1/S1");
        ClientConnectionHandler disconnected = mock(ClientConnectionHandler.class);
        lenient().when(disconnected.getSession()).thenReturn(session);
        sessionManager.registerUsername(disconnected, "u1");
        state = sessionManager.getSessionStates().bind(BoeDialect.V2, "u1", "S1", recording);
        orderManager.setSessionManager(sessionManager);
    }

    private static NewOrderRequest order(String clOrdID, char side, int qty, int maxFloor) {
        NewOrderRequest request = mock(NewOrderRequest.class);
        when(request.getClOrdID()).thenReturn(clOrdID);
        when(request.getSide()).thenReturn((byte) side);
        when(request.getOrderQty()).thenReturn(qty);
        when(request.getMaxFloor()).thenReturn(Math.max(maxFloor, 0));
        when(request.getPrice()).thenReturn(new BigDecimal("1.00"));
        when(request.getSymbol()).thenReturn("AAPL");
        when(request.getOrdType()).thenReturn((byte) '2');
        when(request.getTimeInForce()).thenReturn((byte) (maxFloor < 0 ? '1' : '0'));
        when(request.getCapacity()).thenReturn((byte) 'C');
        when(request.getClearingFirm()).thenReturn("TEST");
        when(request.getEchoFields()).thenReturn(Map.of());
        return request;
    }

    @Test
    void anotherUsersTrade_reachesTheOwnersSessionThroughItsEncoder() {
        assertTrue(orderManager.processNewOrder(order("R1", '2', 30, 10), session).isAcknowledged());

        assertTrue(orderManager.processNewOrder(order("T1", '1', 10, 0), "taker").isAcknowledged());

        assertEquals(List.of("EXECUTED R1 10 passive", "RESTATED R1 L"), events);
        List<byte[]> journal = state.messagesAfter(0);
        assertEquals(2, journal.size(), "Journaled for the disconnected owner, in sequence");
        assertEquals("1 EXECUTED R1 10 passive", new String(journal.get(0), StandardCharsets.US_ASCII));
        assertEquals("2 RESTATED R1 L", new String(journal.get(1), StandardCharsets.US_ASCII));
    }

    @Test
    void ordersWithoutABoeSession_produceNoEvents() {
        assertTrue(orderManager.processNewOrder(order("M1", '2', 5, 0), "maker").isAcknowledged());
        assertTrue(orderManager.processNewOrder(order("T1", '1', 5, 0), "taker").isAcknowledged());

        assertTrue(events.isEmpty());
        assertEquals(0, state.lastSentSequence());
    }

    @Test
    void theSameUserOnBoeV3_doesNotReceiveTheEventsOfABoeV2Order() {
        BoeSessionState v3 = sessionManager.getSessionStates().bind(BoeDialect.V3, "u1", "S1", recording);
        assertTrue(orderManager.processNewOrder(order("R1", '2', 10, 0), session).isAcknowledged());

        assertTrue(orderManager.processNewOrder(order("T1", '1', 10, 0), "taker").isAcknowledged());

        assertEquals(1, state.lastSentSequence());
        assertEquals(0, v3.lastSentSequence());
    }

    @Test
    void doneForDay_restatesPersistingOrders_onlyToConnectedSessions() throws Exception {
        assertTrue(orderManager.processNewOrder(order("DAY", '2', 5, 0), session).isAcknowledged());
        assertTrue(orderManager.processNewOrder(order("GTC", '2', 5, -1), session).isAcknowledged());

        orderManager.restateDoneForDay();
        assertTrue(events.isEmpty(), "The owner is not connected");

        com.boe.simulator.server.session.BoeConnection live = mock(com.boe.simulator.server.session.BoeConnection.class);
        when(live.isRunning()).thenReturn(true);
        state.attach(live);
        orderManager.restateDoneForDay();

        assertEquals(List.of("DONE_FOR_DAY GTC"), events);
        org.mockito.Mockito.verify(live).sendSequenced(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void tradeCancelOrCorrect_reachesTheBoeSideOnly_andLeavesTheOrderAsItWas() {
        assertTrue(orderManager.processNewOrder(order("R1", '2', 30, 10), session).isAcknowledged());
        assertTrue(orderManager.processNewOrder(order("T1", '1', 10, 0), "taker").isAcknowledged());
        Order resting = orderManager.findByClOrdID("R1").orElseThrow();
        Trade trade = new Trade(77L, "AAPL", 1L, "T1", "taker", resting.getOrderID(), "R1", "u1",
                10, new BigDecimal("1.00"), null, (byte) 1, "TEST", Side.BUY);
        events.clear();

        orderManager.notifyTradeCancelledOrCorrected(trade, trade.corrected(new BigDecimal("1.05"), 8));
        orderManager.notifyTradeCancelledOrCorrected(trade, trade.busted());

        assertEquals(List.of("CORRECTED R1 8@1.05 passive", "BUSTED R1 10@1.00 passive"), events);
        assertEquals(10, resting.getCumQty(), "A bust does not reopen the order");
        assertEquals(20, resting.getLeavesQty());
    }

    @Test
    void tradeCancelOrCorrect_skipsAClOrdIDNowUsedByAnotherOrder() {
        assertTrue(orderManager.processNewOrder(order("R1", '2', 30, 10), session).isAcknowledged());
        Trade earlier = new Trade(78L, "AAPL", 1L, "T0", "taker", 999L, "R1", "u1",
                10, new BigDecimal("1.00"), null, (byte) 1, "TEST", Side.BUY);
        events.clear();

        orderManager.notifyTradeCancelledOrCorrected(earlier, earlier.busted());

        assertTrue(events.isEmpty());
    }
}
