package com.boe.simulator.server.connection;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.protocol.message.SessionState;
import com.boe.simulator.protocol.types.BoeTime;
import com.boe.simulator.protocol.v3.V3Codec;
import com.boe.simulator.protocol.v3.V3Field;
import com.boe.simulator.protocol.v3.V3LoginStatus;
import com.boe.simulator.protocol.v3.V3Message;
import com.boe.simulator.protocol.v3.V3Orders;
import com.boe.simulator.protocol.v3.V3ProtocolException;
import com.boe.simulator.protocol.v3.V3Requests;
import com.boe.simulator.server.auth.AuthenticationResult;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.config.PortAttributes;
import com.boe.simulator.server.config.ServerConfiguration;
import com.boe.simulator.server.heartbeat.HeartbeatMonitor;
import com.boe.simulator.server.metrics.HealthMetrics;
import com.boe.simulator.server.ratelimit.OrderRateThreshold;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderEventEncoder;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.session.BoeConnection;
import com.boe.simulator.server.session.BoeDialect;
import com.boe.simulator.server.session.BoeSessionRegistry;
import com.boe.simulator.server.session.BoeSessionState;
import com.boe.simulator.server.session.ClientSession;
import com.boe.simulator.server.session.ClientSessionManager;

public final class V3ConnectionHandler implements Runnable, BoeConnection {
    private static final Logger LOGGER = Logger.getLogger(V3ConnectionHandler.class.getName());

    public enum PortKind {
        UNITIZED, CONVENIENCE, SECONDARY;

        boolean unitized() { return this != CONVENIENCE; }
    }

    static final int UNITIZED_REPLAY_LIMIT = 1000;
    private static final byte LOGOUT_USER_REQUESTED = 'U';
    private static final byte LOGOUT_ADMINISTRATIVE = 'A';
    private static final byte LOGOUT_PROTOCOL_VIOLATION = '!';
    private static final byte QUOTE_NOT_ENABLED = 'F';

    private record Inbound(V3Message message, long receivedAt) {}

    private final Socket socket;
    private final PortKind portKind;
    private final ClientSession session;
    private final AuthenticationService authService;
    private final ClientSessionManager sessionManager;
    private final OrderManager orderManager;
    private final HealthMetrics healthMetrics;
    private final PortAttributes portAttributes;
    private final long deepReplayIdleNanos;
    private final HeartbeatMonitor heartbeatMonitor;
    private final UnacknowledgedMessageGate gate;
    private final V3Codec codec = V3Codec.exchangeSide();
    private final OutboundQueue outbound;
    private final long loginDeadline;
    private final LinkedBlockingQueue<Inbound> inbound = new LinkedBlockingQueue<>();
    private final V3Orders orders = new V3Orders(inbound::size);
    private final BoeV3Responder respond;
    private final OrderEntry orderEntry;
    private long receivedAt;
    private final AtomicBoolean loggedOut = new AtomicBoolean();

    private InputStream inputStream;
    private volatile boolean running;
    private volatile boolean readerDone;
    private final AtomicReference<BoeSessionState> sessionState = new AtomicReference<>();
    /** null until this connection holds the session's login. */
    private volatile String authSessionKey;
    private boolean deepReplay;
    private boolean deepReplayDelivered;
    private long deepReplayDeadline;

    public V3ConnectionHandler(Socket socket, int connectionId, PortKind portKind, ServerConfiguration config,
                               AuthenticationService authService, ClientSessionManager sessionManager,
                               OrderManager orderManager, HealthMetrics healthMetrics) {
        this.socket = socket;
        this.portKind = portKind;
        this.session = new ClientSession(connectionId, socket.getRemoteSocketAddress().toString());
        this.authService = authService;
        this.sessionManager = sessionManager;
        this.orderManager = orderManager;
        this.healthMetrics = healthMetrics;
        this.portAttributes = config.getPortAttributes();
        this.deepReplayIdleNanos = TimeUnit.SECONDS.toNanos(config.getDeepReplayIdleSeconds());
        this.gate = new UnacknowledgedMessageGate(config.getMaxUnacknowledgedMessages(), config.getResumeReadingBelow());
        this.loginDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.getConnectionTimeout());
        this.outbound = new OutboundQueue(config.getMaxOutboundMessages(), config.getWriteTimeoutMillis(), new OutboundListener());
        if (portKind.unitized()) session.liftOpenOrderLimit();
        this.respond = new BoeV3Responder(this, orders, () -> receivedAt);
        int portThreshold = portAttributes.portOrderRateThreshold();
        this.orderEntry = new OrderEntry(orderManager, session, respond, new OrderRateThreshold(portThreshold, portThreshold));
        this.heartbeatMonitor = new HeartbeatMonitor(this, config, V3Message.create(SERVER_HEARTBEAT).toBytes(),
                () -> sendLogout(LOGOUT_PROTOCOL_VIOLATION, "Heartbeat timeout"));
    }

    @Override
    public void run() {
        Thread processor = null;
        try {
            inputStream = socket.getInputStream();
            running = true;
            outbound.start(socket.getOutputStream(), "boe3-writer-" + session.getConnectionId());
            session.setState(SessionState.CONNECTED);
            LOGGER.log(Level.INFO, "[{0}] BOEv3 {1} port connection from {2}",
                    new Object[]{session.getConnectionId(), portKind, session.getRemoteAddress()});
            processor = Thread.ofVirtual().name("boe3-processor-" + session.getConnectionId()).start(this::processLoop);
            readLoop();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, e, () -> "[" + session.getConnectionId() + "] BOEv3 connection error");
        } finally {
            readerDone = true;
            Sockets.join(processor);
            running = false;
            gate.close();
            cleanup();
        }
    }

    private void readLoop() {
        while (running) {
            try {
                gate.awaitReadable();
                if (!running) break;
                V3Message message = codec.read(inputStream);
                session.incrementMessagesReceived();
                session.markInbound();
                healthMetrics.recordBytesReceived(message.toBytes().length);
                if (gate.onRead()) {
                    LOGGER.log(Level.WARNING, "[{0}] {1} unacknowledged messages - pausing socket reads",
                            new Object[]{session.getConnectionId(), gate.unacknowledged()});
                }
                inbound.add(new Inbound(message, BoeTime.nowEpochNanos()));
            } catch (V3ProtocolException e) {
                LOGGER.log(Level.WARNING, "[{0}] Invalid message header, disconnecting: {1}",
                        new Object[]{session.getConnectionId(), e.getMessage()});
                break;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException e) {
                if (running) LOGGER.log(Level.INFO, "[{0}] Connection closed by the member: {1}",
                        new Object[]{session.getConnectionId(), e.getMessage()});
                break;
            }
        }
    }

    private void processLoop() {
        while (running) {
            Inbound next;
            try {
                next = inbound.poll(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (next == null) {
                if (readerDone) break;
                if (!session.isAuthenticated() && System.nanoTime() - loginDeadline >= 0) {
                    LOGGER.log(Level.WARNING, "[{0}] No complete Login Request in time, disconnecting", session.getConnectionId());
                    break;
                }
                if (deepReplay && !deepReplayDelivered && outbound.isIdle()) {
                    deepReplayDelivered = true;
                    deepReplayDeadline = System.nanoTime() + deepReplayIdleNanos;
                }
                if (deepReplayDelivered && System.nanoTime() - deepReplayDeadline >= 0) {
                    logoutAndClose(LOGOUT_ADMINISTRATIVE, "Deep replay complete; idle for "
                            + TimeUnit.NANOSECONDS.toSeconds(deepReplayIdleNanos) + " s");
                }
                continue;
            }
            try {
                receivedAt = next.receivedAt();
                handle(next.message());
            } catch (RuntimeException e) {
                LOGGER.log(Level.SEVERE, e, () -> "[" + session.getConnectionId() + "] Error processing " + next.message());
            } finally {
                if (gate.onAcknowledged()) {
                    LOGGER.log(Level.INFO, "[{0}] {1} unacknowledged messages - resuming socket reads",
                            new Object[]{session.getConnectionId(), gate.unacknowledged()});
                }
            }
        }
        running = false;
        gate.close();
        Sockets.shutdownInput(socket);
    }

    private void handle(V3Message message) {
        if (message.layout() == LOGIN_REQUEST) {
            if (session.isAuthenticated()) protocolViolation("Login Request already accepted on this connection");
            else handleLogin(message);
            return;
        }
        if (!session.isAuthenticated()) {
            protocolViolation("Login Request must be the first message, got " + message.layout().name());
            return;
        }
        if (message.layout() == CLIENT_HEARTBEAT) {
            warnIfHeaderNotZero(message);
            session.updateHeartbeatReceived();
        } else if (message.layout() == LOGOUT_REQUEST) {
            warnIfHeaderNotZero(message);
            sendLogout(LOGOUT_USER_REQUESTED, "User requested");
        } else {
            handleApplication(message);
        }
    }

    private void handleApplication(V3Message message) {
        if (deepReplay) {
            protocolViolation(message.layout().name() + " is not accepted on a deep replay login");
            return;
        }
        BoeSessionState state = sessionState.get();
        int sequenceNumber = message.sequenceNumber();
        if (state.checkInbound(sequenceNumber) == BoeSessionState.InboundCheck.BACKWARD) {
            protocolViolation("Sequence number " + Integer.toUnsignedString(sequenceNumber)
                    + " is not above last processed " + Integer.toUnsignedString(state.lastProcessedInbound()));
            return;
        }
        if (message.layout() == QUOTE_UPDATE || message.layout() == QUOTE_UPDATE_SHORT) {
            respond.quoteUpdateRejected(message.text(QUOTE_UPDATE_ID), QUOTE_NOT_ENABLED);
            return;
        }
        orderEntry.submit(V3Requests.of(message, portAttributes.defaultClearingFirm()), message.matchingUnit(), false);
    }

    private record LoginRequest(String sessionId, String subId, String password, byte replayInstruction,
                                Map<Integer, Long> units) {}

    private void handleLogin(V3Message message) {
        LoginRequest request = new LoginRequest(message.text(SESSION_ID), message.text(SESSION_SUB_ID),
                message.text(PASSWORD), message.character(REPLAY_INSTRUCTION), new LinkedHashMap<>());
        LOGGER.log(Level.INFO, "[{0}] Login Request: SessionId={1} SessionSubId={2} ReplayInstruction={3}",
                new Object[]{session.getConnectionId(), request.sessionId(), request.subId(), (char) request.replayInstruction()});

        String structureError = structureError(message, request);
        if (structureError != null) {
            V3LoginStatus status = structureError.startsWith("ReplayInstruction") ? V3LoginStatus.INVALID_REPLAY_INSTRUCTION
                    : structureError.startsWith("Unit") ? V3LoginStatus.INVALID_UNIT : V3LoginStatus.INVALID_MESSAGE;
            rejectLogin(status, structureError, null);
            return;
        }

        if (request.replayInstruction() == 'D') {
            handleDeepReplayLogin(request);
            return;
        }

        String sessionKey = BoeSessionRegistry.keyOf(BoeDialect.V3, request.sessionId(), request.subId());
        AuthenticationResult auth = authService.authenticate(request.sessionId(), request.password(), sessionKey);
        if (!auth.isAccepted()) {
            rejectLogin(V3LoginStatus.of(auth.toLoginResponseStatusByte()), auth.message(), null);
            return;
        }
        authSessionKey = sessionKey;
        session.setUsername(request.sessionId());
        session.setSessionSubID(request.subId());

        BoeSessionState state = sessionManager.getSessionStates().bind(BoeDialect.V3, request.sessionId(), request.subId(), orders);
        state.lock();
        try {
            long highest = state.lastSentSequence();
            Long listed = request.units().get((int) BoeSessionState.MATCHING_UNIT);
            if (listed != null && listed > highest) {
                endAuthSession();
                rejectLogin(V3LoginStatus.SEQUENCE_AHEAD, "Unit 1 last received " + listed + " but highest sent is " + highest, state);
                return;
            }
            long replayAfter = listed != null ? listed : request.replayInstruction() == 'R' ? 0 : highest;
            if (portKind == PortKind.UNITIZED && highest - replayAfter > UNITIZED_REPLAY_LIMIT) {
                endAuthSession();
                rejectLogin(V3LoginStatus.REPLAY_TOO_DEEP, (highest - replayAfter) + " messages to replay, the limit is "
                        + UNITIZED_REPLAY_LIMIT, state);
                return;
            }
            acceptLogin(state, (int) replayAfter);
        } finally {
            state.unlock();
        }
        heartbeatMonitor.start();
    }

    private void handleDeepReplayLogin(LoginRequest request) {
        AuthenticationResult auth = authService.verifyCredentials(request.sessionId(), request.password());
        if (!auth.isAccepted()) {
            rejectLogin(V3LoginStatus.of(auth.toLoginResponseStatusByte()), auth.message(), null);
            return;
        }
        session.setUsername(request.sessionId());
        session.setSessionSubID(request.subId());

        BoeSessionState state = sessionManager.getSessionStates().bind(BoeDialect.V3, request.sessionId(), request.subId(), orders);
        long lastReceived = request.units().get((int) BoeSessionState.MATCHING_UNIT);
        List<byte[]> missed;
        state.lock();
        try {
            long highest = state.lastSentSequence();
            if (lastReceived > highest) {
                rejectLogin(V3LoginStatus.SEQUENCE_AHEAD, "Unit 1 last received " + lastReceived + " but highest sent is " + highest, state);
                return;
            }
            missed = state.messagesAfter((int) lastReceived);
            deepReplay = true;
            session.setState(SessionState.AUTHENTICATED);
            sendMessage(loginResponse(V3LoginStatus.ACCEPTED, "Accepted", state));
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, e, () -> "[" + session.getConnectionId() + "] Error sending the deep replay Login Response");
            running = false;
            return;
        } finally {
            state.unlock();
        }
        try {
            outbound.sendReplay(missed, null);
            sendMessage(V3Message.create(REPLAY_COMPLETE).toBytes());
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, e, () -> "[" + session.getConnectionId() + "] Error sending the deep replay");
            running = false;
            return;
        }
        LOGGER.log(Level.INFO, "[{0}] Deep replay on {1}: replayed {2} after {3}",
                new Object[]{session.getConnectionId(), state.key(), missed.size(), lastReceived});
        heartbeatMonitor.start();
    }

    private String structureError(V3Message message, LoginRequest request) {
        if (message.matchingUnit() != 0 || message.sequenceNumber() != 0)
            return "MatchingUnit and SequenceNumber must be 0 in a Login Request";
        V3Field invalid = message.invalidField();
        if (invalid != null) return invalid.specName() + " is not " + invalid.type();

        switch (request.replayInstruction()) {
            case 'F', 'R', 'S' -> {
                if (portKind == PortKind.SECONDARY)
                    return "ReplayInstruction " + (char) request.replayInstruction() + ": this inactive port only accepts D";
            }
            case 'D' -> {
                if (portKind != PortKind.SECONDARY) return "ReplayInstruction D needs an inactive unitized port";
            }
            default -> {
                return "ReplayInstruction must be F, S, R or D";
            }
        }

        int count = message.groupEntries();
        if (portKind.unitized() && count > 1) return "Unitized port: NumberOfUnits must be 0 or 1";
        for (int i = 0; i < count; i++) {
            int unit = (int) message.binary(i, UNIT_NUMBER);
            long sequence = message.binary(i, UNIT_SEQUENCE);
            boolean known = unit == BoeSessionState.MATCHING_UNIT;
            if (portKind.unitized() && !known) return "UnitNumber " + unit + " is not the unit of this port (1)";
            if (unit == 0 || request.units().put(unit, sequence) != null) return "UnitNumber " + unit + " is invalid or repeated";
            if (!known && sequence != 0) return "UnitNumber " + unit + " has sent nothing; its sequence must be 0";
        }
        boolean listsUnit1 = request.units().containsKey((int) BoeSessionState.MATCHING_UNIT);
        if (request.replayInstruction() == 'F' && !listsUnit1) return "UnitNumber 1 is missing and ReplayInstruction is F";
        if (request.replayInstruction() == 'D' && !listsUnit1) return "UnitNumber 1 is missing and ReplayInstruction is D";
        return null;
    }

    private void acceptLogin(BoeSessionState state, int replayAfter) {
        sessionState.set(state);
        session.setBoeSessionKey(state.key());
        session.setState(SessionState.AUTHENTICATED);
        sessionManager.registerUsername(this, state.getUsername());
        state.setEventEncoder(orders);
        state.attach(this);
        try {
            sendMessage(loginResponse(V3LoginStatus.ACCEPTED, "Accepted", state));

            OrderEventEncoder encoder = state.eventEncoder();
            if (encoder != null && portAttributes.carriedOrderRestatements() && state.lastSentSequence() == 0) {
                for (Order order : orderManager.carriedOrdersOf(state.key())) state.sendSequenced(encoder.carried(order), null);
            }
            List<byte[]> missed = state.messagesAfter(replayAfter);
            outbound.sendReplay(missed, null);
            sendMessage(V3Message.create(REPLAY_COMPLETE).toBytes());

            LOGGER.log(Level.INFO, "[{0}] Login accepted on {1}: replayed {2} (last sent {3}, last received {4})",
                    new Object[]{session.getConnectionId(), state.key(), missed.size(), state.lastSentSequence(), state.lastProcessedInbound()});
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, e, () -> "[" + session.getConnectionId() + "] Error sending the login response or replay");
        }
    }

    private void rejectLogin(V3LoginStatus status, String text, BoeSessionState state) {
        try {
            sendMessage(loginResponse(status, text, state));
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, e, () -> "[" + session.getConnectionId() + "] Error sending the Login Response");
        }
        session.setState(SessionState.ERROR);
        sessionManager.getStatistics().incrementFailedLogins();
        LOGGER.log(Level.WARNING, "[{0}] Login rejected ({1}): {2}", new Object[]{session.getConnectionId(), status, text});
        running = false;
    }

    private static byte[] loginResponse(V3LoginStatus status, String text, BoeSessionState state) {
        boolean units = state != null && status.reportsUnits();
        V3Message response = V3Message.create(LOGIN_RESPONSE, units ? 1 : 0)
                .character(LOGIN_RESPONSE_STATUS, status.code())
                .text(LOGIN_RESPONSE_TEXT, fit(text, LOGIN_RESPONSE.lengthOf(LOGIN_RESPONSE_TEXT)))
                .binary(CLIENT_SEQUENCE, state != null ? Integer.toUnsignedLong(state.lastProcessedInbound()) : 0);
        if (units) {
            response.binary(0, UNIT_NUMBER, BoeSessionState.MATCHING_UNIT)
                    .binary(0, UNIT_SEQUENCE, Integer.toUnsignedLong(state.lastSentSequence()));
        }
        return response.toBytes();
    }

    private static String fit(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length);
    }

    private void protocolViolation(String text) {
        LOGGER.log(Level.WARNING, "[{0}] Protocol violation - logging out: {1}", new Object[]{session.getConnectionId(), text});
        sendLogout(LOGOUT_PROTOCOL_VIOLATION, text);
    }

    private void sendLogout(byte reason, String text) {
        if (!loggedOut.compareAndSet(false, true)) return;
        session.setState(SessionState.DISCONNECTING);
        heartbeatMonitor.stop();
        try {
            outbound.sendLast(V3Message.create(LOGOUT_RESPONSE)
                    .character(LOGOUT_REASON, reason)
                    .text(LOGOUT_REASON_TEXT, fit(text, LOGOUT_RESPONSE.lengthOf(LOGOUT_REASON_TEXT)))
                    .toBytes());
            LOGGER.log(Level.INFO, "[{0}] → Logout Response ({1}): {2}", new Object[]{session.getConnectionId(), (char) reason, text});
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, e, () -> "[" + session.getConnectionId() + "] Error sending the Logout Response");
        }
        running = false;
    }

    private void endAuthSession() {
        String key = authSessionKey;
        if (key != null) {
            authService.endSession(key);
            authSessionKey = null;
        }
    }

    private void warnIfHeaderNotZero(V3Message message) {
        if (message.matchingUnit() != 0 || message.sequenceNumber() != 0) {
            LOGGER.log(Level.WARNING, "[{0}] {1} should have MatchingUnit 0 and SequenceNumber 0, got {2} / {3}",
                    new Object[]{session.getConnectionId(), message.layout().name(), message.matchingUnit(),
                            Integer.toUnsignedString(message.sequenceNumber())});
        }
    }

    @Override
    public void sendSequenced(IntFunction<byte[]> encoder) throws IOException {
        BoeSessionState state = sessionState.get();
        if (state == null) throw new IllegalStateException("Sequenced message before login on connection " + session.getConnectionId());
        state.sendSequenced(encoder, session.isAuthenticated() ? this::sendMessage : null);
    }

    @Override
    public void sendMessage(byte[] bytes) throws IOException {
        outbound.send(bytes);
        session.markOutbound();
    }

    @Override
    public void awaitOutboundRoom() {
        outbound.awaitRoom();
    }

    private final class OutboundListener implements OutboundQueue.Listener {
        @Override
        public void written(int bytes) {
            session.incrementMessagesSent();
            session.markOutbound();
            healthMetrics.recordBytesSent(bytes);
        }

        @Override
        public void aborted(String reason) {
            if (running) LOGGER.log(Level.WARNING, "[{0}] Disconnecting the member: {1}", new Object[]{session.getConnectionId(), reason});
            running = false;
            gate.close();
            Sockets.close(socket);
        }
    }

    @Override
    public void logoutAndClose(byte reason, String text) {
        sendLogout(reason, text);
        Sockets.shutdownInput(socket);
    }

    @Override
    public ClientSession getSession() { return session; }

    @Override
    public boolean isRunning() { return running; }

    @Override
    public void stop() { running = false; }

    private void cleanup() {
        running = false;
        heartbeatMonitor.shutdown();
        BoeSessionState state = sessionState.get();
        try {
            if (state != null) {
                state.detach(this);
                orderManager.cancelOnDisconnect(state.key());
            }
        } finally {
            endAuthSession();
        }
        outbound.drain();
        Sockets.close(socket);
        session.setState(SessionState.DISCONNECTED);
        LOGGER.log(Level.INFO, "[{0}] BOEv3 connection closed: received {1}, sent {2}",
                new Object[]{session.getConnectionId(), session.getMessagesReceived(), session.getMessagesSent()});
    }
}
