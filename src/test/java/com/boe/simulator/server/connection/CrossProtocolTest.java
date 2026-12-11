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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.boe.simulator.protocol.message.LoginRequestMessage;
import com.boe.simulator.protocol.message.LoginResponseMessage;
import com.boe.simulator.protocol.message.NewOrderMessage;
import com.boe.simulator.protocol.message.OrderAcknowledgmentMessage;
import com.boe.simulator.protocol.message.OrderExecutedMessage;
import com.boe.simulator.protocol.v3.V3Codec;
import com.boe.simulator.protocol.v3.V3Layout;
import com.boe.simulator.protocol.v3.V3Message;
import com.boe.simulator.server.auth.AuthenticationResult;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.config.ServerConfiguration;
import com.boe.simulator.server.connection.V3ConnectionHandler.PortKind;
import com.boe.simulator.server.error.ErrorHandler;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.metrics.HealthMetrics;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.OrderRepository;
import com.boe.simulator.server.order.OrderValidator;
import com.boe.simulator.server.ratelimit.RateLimiter;
import com.boe.simulator.server.session.ClientSessionManager;

/** One book, two dialects: each side of a trade hears about it in the protocol it speaks. */
@Timeout(20)
class CrossProtocolTest {
    private static final byte V2_SERVER_HEARTBEAT = 0x09;

    private final ServerConfiguration config = ServerConfiguration.builder().build();
    private ServerSocket listener;
    private AuthenticationService auth;
    private OrderManager orderManager;
    private ClientSessionManager sessionManager;

    @BeforeEach
    void setUp() throws IOException {
        listener = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        auth = mock(AuthenticationService.class);
        when(auth.authenticate(anyString(), anyString(), anyString())).thenReturn(AuthenticationResult.accepted("ok"));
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
    void aBoev2RestingOrder_tradesWithABoev3Taker() throws Exception {
        try (V2Client maker = v2("U2"); V3Client taker = v3("U3")) {
            maker.send(maker.newOrder("V2-B1", '1', 10));
            OrderAcknowledgmentMessage ack = OrderAcknowledgmentMessage.fromBytes(maker.expect(OrderAcknowledgmentMessage.MESSAGE_TYPE));
            assertEquals("V2-B1", ack.getClOrdID());

            taker.send(v3Order("V3-S1", '2', 4));
            taker.expect(ORDER_ACKNOWLEDGEMENT);
            V3Message removed = taker.expect(ORDER_EXECUTION);
            assertEquals(4, removed.binary(LAST_SHARES));
            assertEquals('R', removed.character(BASE_LIQUIDITY_INDICATOR));

            OrderExecutedMessage added = OrderExecutedMessage.fromBytes(maker.expect(OrderExecutedMessage.MESSAGE_TYPE));
            assertEquals("V2-B1", added.getClOrdID());
            assertEquals(4, added.getLastShares());
            assertEquals(6, added.getLeavesQty());
            assertEquals('A', added.getBaseLiquidityIndicator());
            assertEquals(removed.binary(EXEC_ID), added.getExecID(), "One trade, one ExecID in both protocols");
            assertEquals(0, removed.price(LAST_PX).compareTo(added.getLastPx()));
        }
    }

    @Test
    void aBoev3RestingOrder_tradesWithABoev2Taker() throws Exception {
        try (V3Client maker = v3("U3"); V2Client taker = v2("U2")) {
            maker.send(v3Order("V3-B1", '1', 10));
            assertEquals(1, maker.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());

            taker.send(taker.newOrder("V2-S1", '2', 10));
            taker.expect(OrderAcknowledgmentMessage.MESSAGE_TYPE);
            OrderExecutedMessage removed = OrderExecutedMessage.fromBytes(taker.expect(OrderExecutedMessage.MESSAGE_TYPE));
            assertEquals('R', removed.getBaseLiquidityIndicator());
            assertEquals(0, removed.getLeavesQty());

            V3Message added = maker.expect(ORDER_EXECUTION);
            assertEquals("V3-B1", added.text(CL_ORD_ID));
            assertEquals(10, added.binary(LAST_SHARES));
            assertEquals(0, added.binary(LEAVES_QTY));
            assertEquals('A', added.character(BASE_LIQUIDITY_INDICATOR));
            assertEquals(2, added.sequenceNumber(), "BOEv3 sequences its own session, unaffected by BOEv2 traffic");
            assertEquals(removed.getExecID(), added.binary(EXEC_ID));
        }
    }

    // ── BOEv2 ────────────────────────────────────────────────────────────────

    private V2Client v2(String user) throws IOException {
        Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        Socket server = LoopbackSockets.acceptFrom(listener, client);
        ClientConnectionHandler handler = new ClientConnectionHandler(server, 1, config, auth, sessionManager,
                new ErrorHandler(), new RateLimiter(0), orderManager);
        V2Client c = new V2Client(client, Thread.ofVirtual().start(handler));
        c.send(new LoginRequestMessage(user, "pass", "S1").toBytes());
        assertEquals(LoginResponseMessage.STATUS_ACCEPTED, new LoginResponseMessage(c.read()).getLoginResponseStatus());
        c.read(); // Replay Complete
        return c;
    }

    private static final class V2Client implements AutoCloseable {
        private final Socket socket;
        private final Thread handlerThread;
        private final DataInputStream in;
        private final OutputStream out;
        private int sequence;

        V2Client(Socket socket, Thread handlerThread) throws IOException {
            this.socket = socket;
            this.handlerThread = handlerThread;
            this.in = new DataInputStream(socket.getInputStream());
            this.out = socket.getOutputStream();
        }

        byte[] newOrder(String clOrdID, char side, int qty) {
            NewOrderMessage m = new NewOrderMessage();
            m.setClOrdID(clOrdID);
            m.setSide((byte) side);
            m.setOrderQty(qty);
            m.setSymbol("DIS");
            m.setPrice(new BigDecimal("1.25"));
            m.setOrdType((byte) '2');
            m.setTimeInForce((byte) '1');
            m.setCapacity((byte) 'C');
            m.setClearingFirm("BBBB");
            m.setSequenceNumber(++sequence);
            return m.toBytes();
        }

        void send(byte[] bytes) throws IOException {
            out.write(bytes);
            out.flush();
        }

        byte[] read() throws IOException {
            byte[] header = new byte[4];
            in.readFully(header);
            int length = (header[2] & 0xFF) | ((header[3] & 0xFF) << 8);
            byte[] full = new byte[2 + length];
            System.arraycopy(header, 0, full, 0, 4);
            in.readFully(full, 4, length - 2);
            return full;
        }

        byte[] expect(byte type) throws IOException {
            while (true) {
                byte[] message = read();
                if (message[4] == V2_SERVER_HEARTBEAT) continue;
                assertEquals(type, message[4], () -> String.format("Expected type 0x%02X, got 0x%02X", type, message[4]));
                return message;
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
            join(handlerThread);
        }
    }

    // ── BOEv3 ────────────────────────────────────────────────────────────────

    private static V3Message v3Order(String clOrdID, char side, int qty) {
        return V3Message.create(NEW_ORDER).text(CL_ORD_ID, clOrdID).character(SIDE, (byte) side).binary(ORDER_QTY, qty)
                .text(CLEARING_FIRM, "AAAA").price(PRICE, new BigDecimal("1.25")).character(ORD_TYPE, (byte) '2')
                .character(TIME_IN_FORCE, (byte) '1').text(SYMBOL, "DIS").character(CAPACITY, (byte) 'C');
    }

    private V3Client v3(String user) throws IOException {
        Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        Socket server = LoopbackSockets.acceptFrom(listener, client);
        V3ConnectionHandler handler = new V3ConnectionHandler(server, 2, PortKind.UNITIZED, config, auth, sessionManager,
                orderManager, new HealthMetrics());
        sessionManager.registerHandler(handler);
        V3Client c = new V3Client(client, Thread.ofVirtual().start(handler));
        c.send(V3Message.create(LOGIN_REQUEST, 0).text(SESSION_ID, user).text(SESSION_SUB_ID, "S1")
                .text(PASSWORD, "pass").character(REPLAY_INSTRUCTION, (byte) 'S'));
        assertEquals('A', c.expect(LOGIN_RESPONSE).character(LOGIN_RESPONSE_STATUS));
        c.expect(REPLAY_COMPLETE);
        return c;
    }

    private static final class V3Client implements AutoCloseable {
        private final Socket socket;
        private final Thread handlerThread;
        private final DataInputStream in;
        private final V3Codec codec = V3Codec.memberSide();

        V3Client(Socket socket, Thread handlerThread) throws IOException {
            this.socket = socket;
            this.handlerThread = handlerThread;
            this.in = new DataInputStream(socket.getInputStream());
        }

        void send(V3Message message) throws IOException {
            socket.getOutputStream().write(message.toBytes());
            socket.getOutputStream().flush();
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
            join(handlerThread);
        }
    }

    private static void join(Thread thread) {
        try {
            thread.join(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
