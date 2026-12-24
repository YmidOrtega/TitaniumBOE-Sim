package com.boe.simulator.server.connection;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.boe.simulator.protocol.v3.V3Codec;
import com.boe.simulator.protocol.v3.V3Layout;
import com.boe.simulator.protocol.v3.V3LoginStatus;
import com.boe.simulator.protocol.v3.V3Message;
import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.auth.AuthenticationResult;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.config.PortAttributes;
import com.boe.simulator.server.config.ServerConfiguration;
import com.boe.simulator.server.connection.V3ConnectionHandler.PortKind;
import com.boe.simulator.server.metrics.HealthMetrics;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.session.BoeDialect;
import com.boe.simulator.server.session.BoeSessionState;
import com.boe.simulator.server.session.ClientSessionManager;

@Timeout(20)
class V3ConnectionHandlerTest {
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
        when(auth.verifyCredentials(anyString(), anyString())).thenReturn(AuthenticationResult.accepted("Credentials valid"));
        orderManager = mock(OrderManager.class);
        sessionManager = new ClientSessionManager();
    }

    @AfterEach
    void tearDown() throws IOException {
        listener.close();
    }

    private static final byte[] LAST_BYTES_ON_THE_WIRE = HexFormat.ofDelimiter(" ").parseHex(
            "B0 E3 47 00 F7 01 00 00 00 00 00 00 55 55 73 65 72 20 72 65 71 75 65 73 "
            + "74 65 64 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
            + "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
            + "00");

    @Test
    void firstLogin_isAcceptedWithAPairForUnit1_thenReplayCompleteAndLogout() throws Exception {
        try (Client c = connect(PortKind.CONVENIENCE)) {
            c.send(login('S', Map.of()));

            V3Message response = c.expect(LOGIN_RESPONSE);
            assertEquals('A', response.character(LOGIN_RESPONSE_STATUS));
            assertEquals("Accepted", response.text(LOGIN_RESPONSE_TEXT));
            assertEquals(0, response.binary(CLIENT_SEQUENCE));
            assertEquals(1, response.groupEntries(), "A pair for every unit, even with no messages yet");
            assertEquals(1, response.binary(0, UNIT_NUMBER));
            assertEquals(0, response.binary(0, UNIT_SEQUENCE));
            c.expect(REPLAY_COMPLETE);

            c.send(V3Message.create(LOGOUT_REQUEST).toBytes());
            V3Message logout = c.expect(LOGOUT_RESPONSE);
            assertEquals('U', logout.character(LOGOUT_REASON));
            assertArrayEquals(LAST_BYTES_ON_THE_WIRE, logout.toBytes(), "The bytes engraved on the README plate");
            assertTrue(c.isClosedByServer());
        }
        verify(auth, timeout(2_000)).endSession("V3/U1/S1");
        verify(orderManager, timeout(2_000)).cancelOnDisconnect("V3/U1/S1");
    }

    @Test
    void reconnect_replaysOnlyTheSequencedMessagesAfterTheUnitSequence() throws Exception {
        journal(3);

        try (Client c = connect(PortKind.UNITIZED)) {
            c.send(login('F', Map.of(1, 1L)));

            V3Message response = c.expect(LOGIN_RESPONSE);
            assertEquals('A', response.character(LOGIN_RESPONSE_STATUS));
            assertEquals(3, response.binary(0, UNIT_SEQUENCE), "Highest available sequence for unit 1");
            assertEquals(2, c.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());
            assertEquals(3, c.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());
            c.expect(REPLAY_COMPLETE);
        }
    }

    @Test
    void carriedOrders_areRestatedOnce_onTheFirstLoginOfTheDay() throws Exception {
        Order carried = Order.builder().clOrdID("C1").orderID(7).username("U1").side(Side.BUY).orderQty(10)
                .price(new BigDecimal("1.00")).ordType(OrdType.LIMIT).symbol("AAPL").build();
        when(orderManager.carriedOrdersOf("V3/U1/S1")).thenReturn(List.of(carried));
        ServerConfiguration config = ServerConfiguration.builder()
                .portAttributes(PortAttributes.SPEC_DEFAULTS.withRestatements(false, true)).build();

        try (Client c = connect(PortKind.CONVENIENCE, config)) {
            c.send(login('S', Map.of()));
            c.expect(LOGIN_RESPONSE);
            V3Message restated = c.read();
            assertEquals("C1", restated.text(CL_ORD_ID));
            assertEquals(1, restated.sequenceNumber());
            c.expect(REPLAY_COMPLETE, "Not sent a second time from the journal");
        }
    }

    @Test
    void replayInstruction_decidesWhatHappensToAnUnlistedUnit() throws Exception {
        journal(2);

        try (Client c = connect(PortKind.CONVENIENCE)) {
            c.send(login('S', Map.of()));
            c.expect(LOGIN_RESPONSE);
            c.expect(REPLAY_COMPLETE, "S skips unit 1");
        }
        try (Client c = connect(PortKind.CONVENIENCE)) {
            c.send(login('R', Map.of()));
            c.expect(LOGIN_RESPONSE);
            assertEquals(1, c.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber(), "R replays unit 1 from the start");
            assertEquals(2, c.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());
            c.expect(REPLAY_COMPLETE);
        }
        assertRejected(PortKind.CONVENIENCE, login('F', Map.of()), V3LoginStatus.INVALID_UNIT,
                "UnitNumber 1 is missing and ReplayInstruction is F");
    }

    @Test
    void sequenceAhead_isRejectedWithQ_andStillReportsTheUnit() throws Exception {
        journal(2);

        V3Message response = assertRejected(PortKind.UNITIZED, login('F', Map.of(1, 3L)), V3LoginStatus.SEQUENCE_AHEAD,
                "Unit 1 last received 3 but highest sent is 2");
        assertEquals(1, response.groupEntries());
        assertEquals(2, response.binary(0, UNIT_SEQUENCE));
        verify(auth, timeout(2_000)).endSession("V3/U1/S1");
    }

    @Test
    void unitizedPort_replaysAtMost1000Messages_convenienceHasNoLimit() throws Exception {
        journal(V3ConnectionHandler.UNITIZED_REPLAY_LIMIT + 1);

        V3Message tooDeep = assertRejected(PortKind.UNITIZED, login('R', Map.of()), V3LoginStatus.REPLAY_TOO_DEEP,
                "1001 messages to replay, the limit is 1000");
        assertEquals(1_001, tooDeep.binary(0, UNIT_SEQUENCE));

        try (Client c = connect(PortKind.UNITIZED)) {
            c.send(login('F', Map.of(1, 1L)));
            c.expect(LOGIN_RESPONSE);
            for (int seq = 2; seq <= 1_001; seq++) assertEquals(seq, c.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());
            c.expect(REPLAY_COMPLETE);
        }
        try (Client c = connect(PortKind.CONVENIENCE)) {
            c.send(login('R', Map.of()));
            c.expect(LOGIN_RESPONSE);
            for (int seq = 1; seq <= 1_001; seq++) assertEquals(seq, c.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());
            c.expect(REPLAY_COMPLETE);
        }
    }

    @Test
    void units_followThePortKind() throws Exception {
        assertRejected(PortKind.UNITIZED, login('S', Map.of(2, 0L)), V3LoginStatus.INVALID_UNIT,
                "UnitNumber 2 is not the unit of this port (1)");
        assertRejected(PortKind.UNITIZED, login('S', Map.of(1, 0L, 2, 0L)), V3LoginStatus.INVALID_UNIT,
                "Unitized port: NumberOfUnits must be 0 or 1");
        assertRejected(PortKind.CONVENIENCE, login('S', Map.of(2, 5L)), V3LoginStatus.INVALID_UNIT,
                "UnitNumber 2 has sent nothing; its sequence must be 0");
        assertRejected(PortKind.CONVENIENCE, login('S', Map.of(0, 0L)), V3LoginStatus.INVALID_UNIT,
                "UnitNumber 0 is invalid or repeated");

        try (Client c = connect(PortKind.CONVENIENCE)) {
            c.send(login('F', Map.of(1, 0L, 2, 0L, 3, 0L)));
            assertEquals('A', c.expect(LOGIN_RESPONSE).character(LOGIN_RESPONSE_STATUS), "Units the simulator lacks have sent nothing");
        }
        verify(auth, times(1)).authenticate(anyString(), anyString(), anyString());
    }

    @Test
    void replayInstruction_mustBeFSR_andDeepReplayNeedsAnInactivePort() throws Exception {
        assertRejected(PortKind.UNITIZED, login('D', Map.of(1, 0L)), V3LoginStatus.INVALID_REPLAY_INSTRUCTION,
                "ReplayInstruction D needs an inactive unitized port");
        assertRejected(PortKind.CONVENIENCE, login('D', Map.of(1, 0L)), V3LoginStatus.INVALID_REPLAY_INSTRUCTION,
                "ReplayInstruction D needs an inactive unitized port");
        assertRejected(PortKind.CONVENIENCE, login('Z', Map.of()), V3LoginStatus.INVALID_REPLAY_INSTRUCTION,
                "ReplayInstruction must be F, S, R or D");
    }

    @Test
    void secondaryPort_acceptsOnlyDeepReplay_forItsOwnUnit() throws Exception {
        for (char instruction : new char[]{'F', 'R', 'S'}) {
            assertRejected(PortKind.SECONDARY, login(instruction, Map.of(1, 0L)), V3LoginStatus.INVALID_REPLAY_INSTRUCTION,
                    "ReplayInstruction " + instruction + ": this inactive port only accepts D");
        }
        assertRejected(PortKind.SECONDARY, login('D', Map.of()), V3LoginStatus.INVALID_UNIT,
                "UnitNumber 1 is missing and ReplayInstruction is D");
        assertRejected(PortKind.SECONDARY, login('D', Map.of(2, 0L)), V3LoginStatus.INVALID_UNIT,
                "UnitNumber 2 is not the unit of this port (1)");
        verifyNoInteractions(auth);
    }

    @Test
    void replayTooDeep_onThePrimary_isRecoveredByDeepReplayOnTheSecondary() throws Exception {
        journal(1_500);

        assertRejected(PortKind.UNITIZED, login('F', Map.of(1, 200L)), V3LoginStatus.REPLAY_TOO_DEEP,
                "1300 messages to replay, the limit is 1000");

        try (Client c = connect(PortKind.SECONDARY)) {
            c.send(login('D', Map.of(1, 200L)));
            V3Message response = c.expect(LOGIN_RESPONSE);
            assertEquals('A', response.character(LOGIN_RESPONSE_STATUS));
            assertEquals(1_500, response.binary(0, UNIT_SEQUENCE));
            for (int seq = 201; seq <= 1_500; seq++) assertEquals(seq, c.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());
            c.expect(REPLAY_COMPLETE);

            c.send(V3Message.create(LOGOUT_REQUEST).toBytes());
            assertLogout(c, 'U', "User requested");
            assertTrue(c.isClosedByServer());
        }

        try (Client c = connect(PortKind.UNITIZED)) {
            c.send(login('F', Map.of(1, 1_500L)));
            assertEquals('A', c.expect(LOGIN_RESPONSE).character(LOGIN_RESPONSE_STATUS));
            c.expect(REPLAY_COMPLETE, "Nothing left after the deep replay");
        }
        verify(auth, times(1)).verifyCredentials("U1", "pass");
        verify(orderManager, timeout(2_000).times(1)).cancelOnDisconnect("V3/U1/S1");
    }

    @Test
    void deepReplay_readsTheJournalWithoutTakingTheLiveSession() throws Exception {
        try (Client primary = connect(PortKind.UNITIZED)) {
            primary.send(login('S', Map.of()));
            primary.expect(LOGIN_RESPONSE);
            primary.expect(REPLAY_COMPLETE);
            BoeSessionState state = sessionManager.getSessionStates().get("V3/U1/S1");
            state.deliver(V3ConnectionHandlerTest::ack);
            primary.expect(ORDER_ACKNOWLEDGEMENT);

            try (Client deep = connect(PortKind.SECONDARY)) {
                deep.send(login('D', Map.of(1, 0L)));
                deep.expect(LOGIN_RESPONSE);
                assertEquals(1, deep.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber());
                deep.expect(REPLAY_COMPLETE);

                state.deliver(V3ConnectionHandlerTest::ack);
                assertEquals(2, primary.expect(ORDER_ACKNOWLEDGEMENT).sequenceNumber(), "Live events stay on the primary");

                deep.send(V3Message.create(LOGOUT_REQUEST).toBytes());
                assertLogout(deep, 'U', "User requested");
            }
            assertTrue(state.isConnected(), "Logging out of the deep replay leaves the primary connected");
        }
        verify(auth, timeout(2_000).times(1)).endSession("V3/U1/S1");
    }

    @Test
    void deepReplay_withoutALogout_endsWithAnAdministrativeLogout_evenIfHeartbeating() throws Exception {
        journal(1);
        ServerConfiguration oneSecond = ServerConfiguration.builder().deepReplayIdleSeconds(1).build();

        try (Client c = connect(PortKind.SECONDARY, oneSecond)) {
            c.send(login('D', Map.of(1, 0L)));
            c.expect(LOGIN_RESPONSE);
            c.expect(ORDER_ACKNOWLEDGEMENT);
            c.expect(REPLAY_COMPLETE);
            long start = System.nanoTime();
            for (int i = 0; i < 3; i++) {
                c.send(V3Message.create(CLIENT_HEARTBEAT).toBytes());
                Thread.sleep(300);
            }
            assertLogout(c, 'A', "Deep replay complete; idle for 1 s");
            assertTrue(System.nanoTime() - start < 3_000_000_000L, "Heartbeats do not extend the idle period");
            assertTrue(c.isClosedByServer());
        }
        verifyNoInteractions(orderManager);
    }

    @Test
    void orderTraffic_onADeepReplayLogin_endsWithLogoutBang() throws Exception {
        try (Client c = connect(PortKind.SECONDARY)) {
            c.send(login('D', Map.of(1, 0L)));
            c.expect(LOGIN_RESPONSE);
            c.expect(REPLAY_COMPLETE);

            c.send(V3Message.create(NEW_ORDER).matchingUnit(BoeSessionState.MATCHING_UNIT).sequenceNumber(1).toBytes());
            assertLogout(c, '!', "NewOrderUSOptionsV1 is not accepted on a deep replay login");
            assertTrue(c.isClosedByServer());
        }
        verifyNoInteractions(orderManager);
    }

    @Test
    void deepReplay_keepsTheLoginChecks() throws Exception {
        journal(2);

        assertRejected(PortKind.SECONDARY, login('D', Map.of(1, 3L)), V3LoginStatus.SEQUENCE_AHEAD,
                "Unit 1 last received 3 but highest sent is 2");

        when(auth.verifyCredentials(anyString(), anyString())).thenReturn(AuthenticationResult.rejected("Invalid username or password"));
        assertRejected(PortKind.SECONDARY, login('D', Map.of(1, 0L)), V3LoginStatus.NOT_AUTHORIZED, "Invalid username or password");
        verify(auth, never()).authenticate(anyString(), anyString(), anyString());
        verify(auth, never()).endSession(anyString());
    }

    @Test
    void malformedLogins_areRejectedWithM() throws Exception {
        V3Message sequenced = V3Codec.exchangeSide().decode(login('S', Map.of())).sequenceNumber(1);
        assertRejected(PortKind.CONVENIENCE, sequenced.toBytes(), V3LoginStatus.INVALID_MESSAGE,
                "MatchingUnit and SequenceNumber must be 0 in a Login Request");

        byte[] punctuation = V3Codec.exchangeSide().decode(login('S', Map.of())).text(PASSWORD, "pa-ss").toBytes();
        assertRejected(PortKind.CONVENIENCE, punctuation, V3LoginStatus.INVALID_MESSAGE, "Password is not ALPHANUMERIC");
    }

    @Test
    void authenticationFailures_keepTheirStatus_andReportNoUnits() throws Exception {
        when(auth.authenticate(anyString(), anyString(), anyString()))
                .thenReturn(AuthenticationResult.rejected("Invalid username or password"))
                .thenReturn(AuthenticationResult.sessionInUse("Session already active for this user"));

        V3Message notAuthorized = assertRejected(PortKind.CONVENIENCE, login('S', Map.of()), V3LoginStatus.NOT_AUTHORIZED,
                "Invalid username or password");
        assertEquals(0, notAuthorized.groupEntries());
        assertRejected(PortKind.CONVENIENCE, login('S', Map.of()), V3LoginStatus.SESSION_IN_USE, "Session already active for this user");
        verify(auth, never()).endSession(anyString());
        assertEquals(2, sessionManager.getStatistics().getFailedLogins());
    }

    @Test
    void anIncompleteLogin_isDisconnectedWhenItsTimeIsUp_butALoggedInMemberStays() throws Exception {
        ServerConfiguration oneSecond = ServerConfiguration.builder().connectionTimeout(1_000).build();
        try (Client member = connect(PortKind.UNITIZED, oneSecond); Client incomplete = connect(PortKind.CONVENIENCE, oneSecond)) {
            member.send(login('S', Map.of()));
            member.expect(LOGIN_RESPONSE);
            member.expect(REPLAY_COMPLETE);
            incomplete.send(java.util.Arrays.copyOf(login('S', Map.of()), 10));

            assertTrue(assertTimeoutPreemptively(java.time.Duration.ofSeconds(3), incomplete::isClosedByServer));
            Thread.sleep(300);
            assertTrue(sessionManager.getSessionStates().get("V3/U1/S1").isConnected());
        }
    }

    @Test
    void protocolViolations_endWithLogoutReasonBang() throws Exception {
        try (Client c = connect(PortKind.CONVENIENCE)) {
            c.send(V3Message.create(CLIENT_HEARTBEAT).toBytes());
            assertLogout(c, '!', "Login Request must be the first message, got ClientHeartbeat");
        }
        try (Client c = loggedIn()) {
            c.send(login('S', Map.of()));
            assertLogout(c, '!', "Login Request already accepted on this connection");
        }
        try (Client c = loggedIn()) {
            c.send(V3Message.create(SERVER_HEARTBEAT).toBytes());
            assertTrue(c.isClosedByServer(), "A Cboe to member message is not a member message: no response");
        }
    }

    @Test
    void invalidHeader_disconnectsWithoutAResponse() throws Exception {
        try (Client c = loggedIn()) {
            byte[] v2Marker = V3Message.create(CLIENT_HEARTBEAT).toBytes();
            v2Marker[0] = (byte) 0xBA;
            v2Marker[1] = (byte) 0xBA;
            c.send(v2Marker);
            assertTrue(c.isClosedByServer());
        }
        verify(orderManager, timeout(2_000)).cancelOnDisconnect("V3/U1/S1");
    }

    @Test
    void idlePort_getsServerHeartbeats_andClientHeartbeatsKeepItOpen() throws Exception {
        try (Client c = loggedIn()) {
            c.send(V3Message.create(CLIENT_HEARTBEAT).toBytes());
            assertEquals(SERVER_HEARTBEAT, c.read().layout(), "After a second without other data");
        }
    }

    @Test
    void endOfDay_logsEveryPortOutWithReasonE() throws Exception {
        try (Client c = loggedIn()) {
            sessionManager.logoutAll((byte) 'E', "End of day");
            assertLogout(c, 'E', "End of day");
            assertTrue(c.isClosedByServer());
        }
        assertFalse(sessionManager.getSessionStates().get("V3/U1/S1").isConnected());
    }

    @Test
    void sequencedMessagesOfAConnectedSession_goOutWithUnit1() throws Exception {
        try (Client c = loggedIn()) {
            BoeSessionState state = sessionManager.getSessionStates().get("V3/U1/S1");
            state.deliver(seq -> ack(seq));

            V3Message delivered = c.expect(ORDER_ACKNOWLEDGEMENT);
            assertEquals(1, delivered.sequenceNumber());
            assertEquals(1, delivered.matchingUnit());
        }
    }

    private void journal(int messages) throws IOException {
        BoeSessionState state = sessionManager.getSessionStates().bind(BoeDialect.V3, "U1", "S1", null);
        for (int i = 0; i < messages; i++) state.sendSequenced(V3ConnectionHandlerTest::ack, null);
    }

    private static byte[] ack(int seq) {
        return V3Message.create(ORDER_ACKNOWLEDGEMENT).matchingUnit(BoeSessionState.MATCHING_UNIT).sequenceNumber(seq).toBytes();
    }

    private static byte[] login(char replayInstruction, Map<Integer, Long> units) {
        V3Message login = V3Message.create(LOGIN_REQUEST, units.size())
                .text(SESSION_ID, "U1").text(SESSION_SUB_ID, "S1").text(PASSWORD, "pass")
                .character(REPLAY_INSTRUCTION, (byte) replayInstruction);
        int i = 0;
        for (var unit : new java.util.TreeMap<>(units).entrySet()) {
            login.binary(i, UNIT_NUMBER, unit.getKey()).binary(i++, UNIT_SEQUENCE, unit.getValue());
        }
        return login.toBytes();
    }

    private V3Message assertRejected(PortKind kind, byte[] login, V3LoginStatus status, String text) throws Exception {
        try (Client c = connect(kind)) {
            c.send(login);
            V3Message response = c.expect(LOGIN_RESPONSE);
            assertEquals(status.code(), response.character(LOGIN_RESPONSE_STATUS));
            assertEquals(text, response.text(LOGIN_RESPONSE_TEXT));
            assertTrue(c.isClosedByServer(), "A rejected login closes the connection");
            return response;
        }
    }

    private static void assertLogout(Client c, char reason, String text) throws IOException {
        V3Message logout = c.expect(LOGOUT_RESPONSE);
        assertEquals(reason, logout.character(LOGOUT_REASON));
        assertEquals(text, logout.text(LOGOUT_REASON_TEXT));
    }

    private Client loggedIn() throws IOException {
        Client c = connect(PortKind.CONVENIENCE);
        c.send(login('S', Map.of()));
        assertEquals('A', c.expect(LOGIN_RESPONSE).character(LOGIN_RESPONSE_STATUS));
        c.expect(REPLAY_COMPLETE);
        return c;
    }

    private Client connect(PortKind kind) throws IOException {
        return connect(kind, ServerConfiguration.builder().build());
    }

    private Client connect(PortKind kind, ServerConfiguration config) throws IOException {
        Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        Socket server = LoopbackSockets.acceptFrom(listener, client);
        V3ConnectionHandler handler = new V3ConnectionHandler(server, connectionIds.incrementAndGet(), kind,
                config, auth, sessionManager, orderManager, new HealthMetrics());
        sessionManager.registerHandler(handler);
        return new Client(client, Thread.ofVirtual().start(handler));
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

        void send(byte[] bytes) throws IOException {
            out.write(bytes);
            out.flush();
        }

        V3Message read() throws IOException {
            return codec.read(in);
        }

        V3Message expect(V3Layout layout) throws IOException {
            return expect(layout, layout.name());
        }

        V3Message expect(V3Layout layout, String why) throws IOException {
            while (true) {
                V3Message message = read();
                if (message.layout() == SERVER_HEARTBEAT) continue;
                assertEquals(layout, message.layout(), why);
                if (!layout.isSequenced()) {
                    assertEquals(0, message.matchingUnit(), "Session messages have MatchingUnit 0");
                    assertEquals(0, message.sequenceNumber(), "Session messages are unsequenced");
                }
                return message;
            }
        }

        boolean isClosedByServer() throws IOException {
            try {
                while (true) {
                    V3Message message = read();
                    if (message.layout() != SERVER_HEARTBEAT) fail("Unexpected " + message);
                }
            } catch (EOFException | SocketException e) {
                return true;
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
