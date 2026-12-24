package com.boe.simulator.server.connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.boe.simulator.protocol.message.LoginRequestMessage;
import com.boe.simulator.protocol.v3.V3Field;
import com.boe.simulator.protocol.v3.V3Message;
import com.boe.simulator.protocol.v3.V3Messages;
import com.boe.simulator.server.auth.AuthenticationResult;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.config.ServerConfiguration;
import com.boe.simulator.server.error.ErrorHandler;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.metrics.HealthMetrics;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.OrderRepository;
import com.boe.simulator.server.order.OrderValidator;
import com.boe.simulator.server.order.request.NewOrderRequest;
import com.boe.simulator.server.ratelimit.RateLimiter;
import com.boe.simulator.server.session.BoeConnection;
import com.boe.simulator.server.session.BoeDialect;
import com.boe.simulator.server.session.BoeSessionState;
import com.boe.simulator.server.session.ClientSessionManager;

/** A member that stops reading only hurts itself. Its socket is a fake whose writes wait until it is closed. */
@Timeout(20)
class SlowMemberIsolationTest {
    private static final int WRITE_TIMEOUT_MILLIS = 1_000;

    private OrderManager orderManager;
    private ClientSessionManager sessionManager;
    private AuthenticationService auth;

    private static final class StuckSocket extends Socket {
        private final byte[] login;
        private final CountDownLatch writing = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);
        private int read;

        StuckSocket(byte[] login) { this.login = login; }

        private void awaitClose() throws SocketException {
            try {
                closed.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new SocketException("Socket closed");
        }

        @Override public InputStream getInputStream() {
            return new InputStream() {
                @Override public int read() throws SocketException {
                    if (read == login.length) awaitClose();
                    return login[read++] & 0xFF;
                }

                @Override public int read(byte[] buffer, int offset, int length) throws SocketException {
                    buffer[offset] = (byte) read();
                    return 1;
                }
            };
        }

        @Override public OutputStream getOutputStream() {
            return new OutputStream() {
                @Override public void write(int b) throws SocketException { awaitClose(); }

                @Override public void write(byte[] bytes) throws SocketException {
                    writing.countDown();
                    awaitClose();
                }
            };
        }

        @Override public SocketAddress getRemoteSocketAddress() { return new InetSocketAddress("127.0.0.1", 50_000); }
        @Override public synchronized void setSoTimeout(int timeout) {}
        @Override public void shutdownInput() { closed.countDown(); }
        @Override public void close() { closed.countDown(); }
    }

    @BeforeEach
    void setUp() {
        orderManager = new OrderManager(mock(OrderRepository.class), new OrderValidator(),
                new MatchingEngine(mock(OrderRepository.class), mock(TradeRepository.class)));
        sessionManager = new ClientSessionManager();
        orderManager.setSessionManager(sessionManager);
        auth = mock(AuthenticationService.class);
        when(auth.authenticate(anyString(), anyString(), anyString())).thenReturn(AuthenticationResult.accepted("ok"));
    }

    private BoeConnection connect(BoeDialect dialect, StuckSocket socket) {
        ServerConfiguration config = ServerConfiguration.builder().outboundQueue(100, WRITE_TIMEOUT_MILLIS).build();
        BoeConnection handler = dialect == BoeDialect.V2
                ? new ClientConnectionHandler(socket, 1, config, auth, sessionManager, new ErrorHandler(), new RateLimiter(0), orderManager)
                : new V3ConnectionHandler(socket, 1, V3ConnectionHandler.PortKind.CONVENIENCE, config, auth, sessionManager,
                        orderManager, new HealthMetrics());
        sessionManager.registerHandler(handler);
        return handler;
    }

    private static byte[] login(BoeDialect dialect) {
        if (dialect == BoeDialect.V2) return new LoginRequestMessage("U1", "pass", "S1").toBytes();
        return V3Message.create(V3Messages.LOGIN_REQUEST, 0).text(V3Field.SESSION_ID, "U1").text(V3Field.SESSION_SUB_ID, "S1")
                .text(V3Field.PASSWORD, "pass").character(V3Field.REPLAY_INSTRUCTION, (byte) 'S').toBytes();
    }

    private static NewOrderRequest order(String clOrdID, char side) {
        NewOrderRequest request = mock(NewOrderRequest.class);
        when(request.getClOrdID()).thenReturn(clOrdID);
        when(request.getSide()).thenReturn((byte) side);
        when(request.getOrderQty()).thenReturn(10);
        when(request.getPrice()).thenReturn(new BigDecimal("1.00"));
        when(request.getSymbol()).thenReturn("AAPL");
        when(request.getOrdType()).thenReturn((byte) '2');
        when(request.getTimeInForce()).thenReturn((byte) '0');
        when(request.getCapacity()).thenReturn((byte) 'C');
        when(request.getClearingFirm()).thenReturn("TEST");
        when(request.getEchoFields()).thenReturn(Map.of());
        return request;
    }

    @ParameterizedTest
    @EnumSource(BoeDialect.class)
    void itsSymbolKeepsTrading_andItIsDisconnectedWithItsFillsJournaled(BoeDialect dialect) throws Exception {
        StuckSocket socket = new StuckSocket(login(dialect));
        BoeConnection slow = connect(dialect, socket);
        Thread connection = Thread.ofVirtual().start((Runnable) slow);
        BoeSessionState state = awaitLogin(slow);
        assertTrue(socket.writing.await(5, TimeUnit.SECONDS), "Its Login Response is stuck on the socket");

        assertTrue(orderManager.processNewOrder(order("R1", '2'), slow.getSession()).isAcknowledged());
        assertTrue(orderManager.processNewOrder(order("R2", '2'), slow.getSession()).isAcknowledged());
        NewOrderRequest first = order("T1", '1');
        NewOrderRequest second = order("T2", '1');
        assertTimeoutPreemptively(Duration.ofMillis(WRITE_TIMEOUT_MILLIS / 2), () -> {
            assertTrue(orderManager.processNewOrder(first, "taker").isAcknowledged());
            assertTrue(orderManager.processNewOrder(second, "other").isAcknowledged());
        }, "Matching never waits for the member that does not read");
        assertEquals(2, state.lastSentSequence(), "Both fills wait for its replay");

        connection.join(5_000);
        assertFalse(connection.isAlive(), "Disconnected by the write timeout");
        assertFalse(state.isConnected());
    }

    @Test
    void endOfDay_doesNotWaitForIt() throws Exception {
        StuckSocket socket = new StuckSocket(login(BoeDialect.V3));
        BoeConnection slow = connect(BoeDialect.V3, socket);
        Thread connection = Thread.ofVirtual().start((Runnable) slow);
        awaitLogin(slow);
        assertTrue(socket.writing.await(5, TimeUnit.SECONDS));

        assertTimeoutPreemptively(Duration.ofMillis(WRITE_TIMEOUT_MILLIS / 2), () -> sessionManager.logoutAll((byte) 'E', "End of day"));

        connection.join(5_000);
        assertFalse(connection.isAlive());
    }

    private BoeSessionState awaitLogin(BoeConnection connection) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            BoeSessionState state = sessionManager.getSessionStates().get(connection.getSession().getBoeSessionKey());
            if (state != null && state.isConnected()) return state;
            Thread.sleep(5);
        }
        throw new AssertionError("Login did not complete");
    }
}
