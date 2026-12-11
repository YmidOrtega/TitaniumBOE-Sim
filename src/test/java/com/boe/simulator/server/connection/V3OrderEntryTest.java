package com.boe.simulator.server.connection;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.boe.simulator.protocol.v3.V3Codec;
import com.boe.simulator.protocol.v3.V3Layout;
import com.boe.simulator.protocol.v3.V3Message;
import com.boe.simulator.server.auth.AuthenticationResult;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.config.PortAttributes;
import com.boe.simulator.server.config.ServerConfiguration;
import com.boe.simulator.server.connection.V3ConnectionHandler.PortKind;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.metrics.HealthMetrics;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.OrderValidator;
import com.boe.simulator.server.order.OrderRepository;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.session.ClientSessionManager;

@Timeout(20)
class V3OrderEntryTest {
    private final AtomicInteger connectionIds = new AtomicInteger();
    private ServerSocket listener;
    private AuthenticationService auth;
    private OrderManager orderManager;
    private ClientSessionManager sessionManager;

    @BeforeEach
    void setUp() throws IOException {
        listener = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        auth = mock(AuthenticationService.class);
        when(auth.authenticate(anyString(), anyString(), anyString())).thenReturn(AuthenticationResult.accepted("Login successful"));
        MatchingEngine engine = new MatchingEngine(mock(OrderRepository.class), mock(TradeRepository.class));
        orderManager = new OrderManager(mock(OrderRepository.class), new OrderValidator(), engine);
        sessionManager = new ClientSessionManager();
        orderManager.setSessionManager(sessionManager);
    }

    @AfterEach
    void tearDown() throws IOException {
        listener.close();
    }

    @Test
    void newOrder_isAcknowledgedOnUnit1_withTheOrderAndWhenItWasReceived() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            long before = System.currentTimeMillis() * 1_000_000L;
            c.send(newOrder("A1", '1', 10, "AAAA").sequenceNumber(1));

            V3Message ack = c.expect(ORDER_ACKNOWLEDGEMENT);
            assertEquals(1, ack.sequenceNumber());
            assertEquals(1, ack.matchingUnit());
            assertEquals("A1", ack.text(CL_ORD_ID));
            assertTrue(ack.binary(ORDER_ID) > 0);
            assertEquals('1', ack.character(SIDE));
            assertEquals(0, new BigDecimal("1.25").compareTo(ack.price(PRICE)));
            assertEquals("AAPL", ack.text(SYMBOL));
            assertEquals("AAAA", ack.text(CLEARING_FIRM));
            assertEquals(10, ack.binary(LEAVES_QTY));
            assertEquals(0, new BigDecimal("1.25").compareTo(ack.price(WORKING_PRICE)));
            assertEquals(0, ack.binary(IN_FLIGHT), "Nothing else was waiting for the matching engine");
            assertTrue(ack.binary(REQUEST_RECEIVED_TIME) >= before);
            assertTrue(ack.binary(TRANSACTION_TIME) >= ack.binary(REQUEST_RECEIVED_TIME));
        }
    }

    @Test
    void crossingOrders_executeOnBothSessions_withTheirOwnLiquidity() throws Exception {
        try (Client buyer = loggedIn("U1", PortKind.UNITIZED); Client seller = loggedIn("U2", PortKind.CONVENIENCE)) {
            buyer.send(newOrder("B1", '1', 10, "AAAA"));
            buyer.expect(ORDER_ACKNOWLEDGEMENT);

            seller.send(newOrder("S1", '2', 4, "BBBB"));
            seller.expect(ORDER_ACKNOWLEDGEMENT);
            V3Message removed = seller.expect(ORDER_EXECUTION);
            assertEquals("S1", removed.text(CL_ORD_ID));
            assertEquals(4, removed.binary(LAST_SHARES));
            assertEquals('R', removed.character(BASE_LIQUIDITY_INDICATOR));
            assertEquals(0, removed.binary(LEAVES_QTY));

            V3Message added = buyer.expect(ORDER_EXECUTION);
            assertEquals("B1", added.text(CL_ORD_ID));
            assertEquals('A', added.character(BASE_LIQUIDITY_INDICATOR));
            assertEquals(6, added.binary(LEAVES_QTY));
            assertEquals(removed.binary(EXEC_ID), added.binary(EXEC_ID), "One trade, one ExecID");
            assertEquals(2, added.sequenceNumber(), "Sequenced after the buyer's own acknowledgement");
        }
    }

    @Test
    void cancel_namesTheClOrdIDOfTheLatestModify() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(newOrder("A1", '1', 10, "AAAA"));
            c.expect(ORDER_ACKNOWLEDGEMENT);

            c.send(V3Message.create(MODIFY_ORDER).text(CL_ORD_ID, "A2").text(ORIG_CL_ORD_ID, "A1").text(CLEARING_FIRM, "AAAA")
                    .binary(ORDER_QTY, 5).price(PRICE, new BigDecimal("1.20")).character(ORD_TYPE, (byte) '2'));
            V3Message modified = c.expect(ORDER_MODIFIED);
            assertEquals("A2", modified.text(CL_ORD_ID));
            assertEquals("A1", modified.text(ORIG_CL_ORD_ID));
            assertEquals(5, modified.binary(LEAVES_QTY));
            assertEquals(0, new BigDecimal("1.20").compareTo(modified.price(PRICE)));

            c.send(V3Message.create(CANCEL_ORDER).text(ORIG_CL_ORD_ID, "A2").text(CLEARING_FIRM, "AAAA"));
            V3Message cancelled = c.expect(ORDER_CANCELLED);
            assertEquals("A2", cancelled.text(CL_ORD_ID));
            assertEquals('U', cancelled.character(CANCEL_REASON));
            assertTrue(cancelled.binary(REQUEST_RECEIVED_TIME) > 0);
        }
    }

    @Test
    void cancelAndModify_withoutAnEfid_areRejected() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(newOrder("A1", '1', 10, "AAAA"));
            c.expect(ORDER_ACKNOWLEDGEMENT);

            c.send(V3Message.create(CANCEL_ORDER).text(ORIG_CL_ORD_ID, "A1").text(ROUTING_FIRM_ID, "RFRM"));
            V3Message cancelRejected = c.expect(CANCEL_REJECTED);
            assertEquals("A1", cancelRejected.text(CL_ORD_ID));
            assertEquals("ClearingFirm (EFID) is required on a Cancel Order", cancelRejected.text(TEXT));
            assertEquals("RFRM", cancelRejected.text(ROUTING_FIRM_ID), "Echoed as sent");

            c.send(V3Message.create(MODIFY_ORDER).text(CL_ORD_ID, "A2").text(ORIG_CL_ORD_ID, "A1")
                    .binary(ORDER_QTY, 5).price(PRICE, new BigDecimal("1.25")).character(ORD_TYPE, (byte) '2'));
            V3Message modifyRejected = c.expect(MODIFY_REJECTED);
            assertEquals("A2", modifyRejected.text(CL_ORD_ID));
            assertEquals("A1", modifyRejected.text(ORIG_CL_ORD_ID));
            assertEquals("ClearingFirm (EFID) is required on a Modify Order", modifyRejected.text(TEXT));
        }
    }

    @Test
    void portDefaultEfid_fillsABlankClearingFirm_onNewOrderModifyAndCancel() throws Exception {
        PortAttributes withDefault = PortAttributes.SPEC_DEFAULTS.withDefaults(null, "DFLT", null);
        orderManager.setPortAttributes(withDefault);
        ServerConfiguration config = ServerConfiguration.builder().portAttributes(withDefault).build();

        try (Client c = loggedIn("U1", PortKind.UNITIZED, config)) {
            c.send(newOrder("A1", '1', 10, null));
            assertEquals("DFLT", c.expect(ORDER_ACKNOWLEDGEMENT).text(CLEARING_FIRM));

            c.send(V3Message.create(MODIFY_ORDER).text(CL_ORD_ID, "A2").text(ORIG_CL_ORD_ID, "A1")
                    .binary(ORDER_QTY, 5).price(PRICE, new BigDecimal("1.25")).character(ORD_TYPE, (byte) '2'));
            assertEquals(5, c.expect(ORDER_MODIFIED).binary(LEAVES_QTY));

            c.send(V3Message.create(CANCEL_ORDER).text(ORIG_CL_ORD_ID, "A2"));
            assertEquals("A2", c.expect(ORDER_CANCELLED).text(CL_ORD_ID));
        }
    }

    @Test
    void invalidNewOrder_isRejectedUnsequenced_withTheEfidEchoed() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(newOrder("A1", '1', 10, "AAAA").text(SYMBOL, "aapl"));

            V3Message rejected = c.expect(ORDER_REJECTED);
            assertEquals(0, rejected.sequenceNumber());
            assertEquals("A1", rejected.text(CL_ORD_ID));
            assertEquals("AAAA", rejected.text(CLEARING_FIRM));
            assertTrue(rejected.text(TEXT).startsWith("Symbol"), rejected.text(TEXT));
        }
    }

    @Test
    void nonZeroMatchingUnit_isRejected() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(newOrder("A1", '1', 10, "AAAA").matchingUnit(1));
            assertEquals("MatchingUnit must be 0 for inbound messages", c.expect(ORDER_REJECTED).text(TEXT));
        }
    }

    @Test
    void quoteUpdate_isRejectedAsNotEnabledForQuotes() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(V3Message.create(QUOTE_UPDATE_SHORT).text(QUOTE_UPDATE_ID, "Q1"));

            V3Message rejected = c.expect(QUOTE_UPDATE_REJECTED);
            assertEquals("Q1", rejected.text(QUOTE_UPDATE_ID));
            assertEquals('F', rejected.character(QUOTE_REJECT_REASON));
        }
    }

    @Test
    void massCancel_acknowledgesTheCount_orIsRejectedWithItsOwnMessage() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(newOrder("A1", '1', 10, "AAAA"));
            c.expect(ORDER_ACKNOWLEDGEMENT);
            c.send(newOrder("A2", '1', 10, "AAAA"));
            c.expect(ORDER_ACKNOWLEDGEMENT);

            c.send(V3Message.create(MASS_CANCEL_ORDER).text(MASS_CANCEL_ID, "M1").text(MASS_CANCEL_INST, "FS").text(CLEARING_FIRM, "AAAA"));
            V3Message ack = c.expect(MASS_CANCEL_ACKNOWLEDGEMENT);
            assertEquals("M1", ack.text(MASS_CANCEL_ID));
            assertEquals(2, ack.binary(CANCELLED_ORDER_COUNT));

            c.send(V3Message.create(MASS_CANCEL_ORDER).text(MASS_CANCEL_ID, "M2").text(MASS_CANCEL_INST, "FS"));
            V3Message rejected = c.expect(MASS_CANCEL_REJECTED);
            assertEquals("M2", rejected.text(MASS_CANCEL_ID));
            assertEquals("ClearingFirm is required with Clearing Firm Filter F", rejected.text(TEXT));
        }
    }

    @Test
    void purge_isAcknowledgedFromTheTargetUnit() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(newOrder("A1", '1', 10, "AAAA"));
            c.expect(ORDER_ACKNOWLEDGEMENT);

            c.send(V3Message.create(PURGE_ORDERS).text(MASS_CANCEL_ID, "P1").text(MASS_CANCEL_INST, "FA").text(CLEARING_FIRM, "AAAA"));
            V3Message ack = c.expect(PURGE_ACKNOWLEDGEMENT);
            assertEquals("P1", ack.text(MASS_CANCEL_ID));
            assertEquals(1, ack.binary(CANCELLED_ORDER_COUNT));
            V3Message notification = c.expect(PURGE_NOTIFICATION);
            assertEquals(1, notification.binary(CANCELLED_ORDER_COUNT));
            assertEquals("AAAA", notification.text(CLEARING_FIRM));
            assertEquals('N', notification.character(MASS_CANCEL_LOCKOUT));

            c.send(V3Message.create(PURGE_ORDERS).text(MASS_CANCEL_ID, "P2"));
            assertEquals("MassCancelInst is required for a Purge Orders", c.expect(PURGE_REJECTED).text(TEXT));
        }
    }

    @Test
    void resetRisk_isAcknowledgedWithItsRiskStatusId() throws Exception {
        try (Client c = loggedIn("U1", PortKind.UNITIZED)) {
            c.send(V3Message.create(RESET_RISK).text(RISK_STATUS_ID, "R1").text(RISK_RESET, "F").text(CLEARING_FIRM, "AAAA"));

            V3Message ack = c.expect(RESET_RISK_ACKNOWLEDGEMENT);
            assertEquals("R1", ack.text(RISK_STATUS_ID));
            assertNotEquals(0, ack.character(RISK_RESET_RESULT));
        }
    }

    @Test
    void unitizedPorts_haveNoOpenOrderLimit_convenienceOnesKeepIt() throws Exception {
        orderManager.setMaxOpenOrdersPerSession(1);
        try (Client unitized = loggedIn("U1", PortKind.UNITIZED); Client convenience = loggedIn("U2", PortKind.CONVENIENCE)) {
            unitized.send(newOrder("A1", '1', 10, "AAAA"));
            unitized.expect(ORDER_ACKNOWLEDGEMENT);
            unitized.send(newOrder("A2", '1', 10, "AAAA"));
            unitized.expect(ORDER_ACKNOWLEDGEMENT);

            convenience.send(newOrder("C1", '1', 10, "BBBB"));
            convenience.expect(ORDER_ACKNOWLEDGEMENT);
            convenience.send(newOrder("C2", '1', 10, "BBBB"));
            assertEquals("Max open orders count exceeded (1)", convenience.expect(ORDER_REJECTED).text(TEXT));
        }
    }

    private static V3Message newOrder(String clOrdID, char side, int qty, String efid) {
        return V3Message.create(NEW_ORDER).text(CL_ORD_ID, clOrdID).character(SIDE, (byte) side).binary(ORDER_QTY, qty)
                .text(CLEARING_FIRM, efid).price(PRICE, new BigDecimal("1.25")).character(ORD_TYPE, (byte) '2')
                .character(TIME_IN_FORCE, (byte) '1').text(SYMBOL, "AAPL").character(CAPACITY, (byte) 'C');
    }

    private Client loggedIn(String user, PortKind kind) throws IOException {
        return loggedIn(user, kind, ServerConfiguration.builder().build());
    }

    private Client loggedIn(String user, PortKind kind, ServerConfiguration config) throws IOException {
        Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        Socket server = LoopbackSockets.acceptFrom(listener, client);
        V3ConnectionHandler handler = new V3ConnectionHandler(server, connectionIds.incrementAndGet(), kind,
                config, auth, sessionManager, orderManager, new HealthMetrics());
        sessionManager.registerHandler(handler);
        Client c = new Client(client, Thread.ofVirtual().start(handler));
        c.out.write(V3Message.create(LOGIN_REQUEST, 0).text(SESSION_ID, user).text(SESSION_SUB_ID, "S1")
                .text(PASSWORD, "pass").character(REPLAY_INSTRUCTION, (byte) 'S').toBytes());
        assertEquals('A', c.expect(LOGIN_RESPONSE).character(LOGIN_RESPONSE_STATUS));
        c.expect(REPLAY_COMPLETE);
        return c;
    }

    private static final class Client implements AutoCloseable {
        private final Socket socket;
        private final Thread handlerThread;
        private final DataInputStream in;
        private final OutputStream out;
        private final V3Codec codec = V3Codec.memberSide();

        Client(Socket socket, Thread handlerThread) throws IOException {
            this.socket = socket;
            this.handlerThread = handlerThread;
            this.in = new DataInputStream(socket.getInputStream());
            this.out = socket.getOutputStream();
        }

        void send(V3Message message) throws IOException {
            out.write(message.toBytes());
            out.flush();
        }

        V3Message expect(V3Layout layout) throws IOException {
            while (true) {
                V3Message message = codec.read(in);
                if (message.layout() == SERVER_HEARTBEAT) continue;
                assertEquals(layout, message.layout(), () -> "Got " + message);
                return message;
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
            try {
                handlerThread.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
