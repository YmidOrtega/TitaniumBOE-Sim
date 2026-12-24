package com.boe.simulator.server.connection;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.protocol.message.BoeV2EventEncoder;
import com.boe.simulator.protocol.message.*;
import com.boe.simulator.protocol.serialization.BoeMessageSerializer;
import com.boe.simulator.protocol.types.MessageType;
import com.boe.simulator.server.auth.AuthenticationResult;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.config.ServerConfiguration;
import com.boe.simulator.server.error.ErrorHandler;
import com.boe.simulator.server.heartbeat.HeartbeatMonitor;
import com.boe.simulator.server.metrics.HealthMetrics;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.ratelimit.OrderRateThreshold;
import com.boe.simulator.server.config.PortAttributes;
import com.boe.simulator.server.ratelimit.RateLimiter;
import com.boe.simulator.server.session.BoeConnection;
import com.boe.simulator.server.session.BoeDialect;
import com.boe.simulator.server.session.BoeSessionRegistry;
import com.boe.simulator.server.session.BoeSessionState;
import com.boe.simulator.server.session.ClientSession;
import com.boe.simulator.server.session.ClientSessionManager;
import com.boe.simulator.server.validation.MessageValidator;

public class ClientConnectionHandler implements Runnable, BoeConnection {
    private static final Logger LOGGER = Logger.getLogger(ClientConnectionHandler.class.getName());

    private final Socket socket;
    private final ClientSession session;
    private final BoeMessageSerializer serializer;
    private final AuthenticationService authService;
    private final HeartbeatMonitor heartbeatMonitor;
    private final ClientSessionManager sessionManager;
    private final ErrorHandler errorHandler;
    private final RateLimiter rateLimiter;
    private final OrderManager orderManager;
    private final HealthMetrics healthMetrics;

    private InputStream inputStream;
    private volatile boolean running;
    private volatile boolean readerDone;
    private final OutboundQueue outbound;
    private final long loginDeadline;
    private final LinkedBlockingQueue<Inbound> inbound = new LinkedBlockingQueue<>();
    private final UnacknowledgedMessageGate gate;
    private final OrderEntry orderEntry;
    private final PortAttributes portAttributes;
    private volatile boolean replayInProgress;
    private volatile BoeSessionState sessionState;
    /** null until this connection holds the session's login. */
    private volatile String authSessionKey;

    private record Inbound(BoeMessage message, boolean receivedDuringReplay) {}

    public ClientConnectionHandler(Socket socket, int connectionId, ServerConfiguration config, AuthenticationService authService, ClientSessionManager sessionManager, ErrorHandler errorHandler, RateLimiter rateLimiter, OrderManager orderManager) {
        this(socket, connectionId, config, authService, sessionManager, errorHandler, rateLimiter, orderManager, new HealthMetrics());
    }

    public ClientConnectionHandler(Socket socket, int connectionId, ServerConfiguration config, AuthenticationService authService, ClientSessionManager sessionManager, ErrorHandler errorHandler, RateLimiter rateLimiter, OrderManager orderManager, HealthMetrics healthMetrics) {
        this.socket = socket;
        this.session = new ClientSession(connectionId, socket.getRemoteSocketAddress().toString());
        this.serializer = new BoeMessageSerializer();
        this.authService = authService;
        this.heartbeatMonitor = new HeartbeatMonitor(this, config);
        this.sessionManager = sessionManager;
        this.running = false;
        this.errorHandler = errorHandler;
        this.rateLimiter = rateLimiter;
        this.orderManager = orderManager;
        this.healthMetrics = healthMetrics;
        this.gate = new UnacknowledgedMessageGate(config.getMaxUnacknowledgedMessages(), config.getResumeReadingBelow());
        this.loginDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.getConnectionTimeout());
        this.outbound = new OutboundQueue(config.getMaxOutboundMessages(), config.getWriteTimeoutMillis(), new OutboundListener());
        this.portAttributes = config.getPortAttributes();
        this.orderEntry = new OrderEntry(orderManager, session, new BoeV2Responder(this), new OrderRateThreshold(
                config.getPortAttributes().portOrderRateThreshold(), config.getPortAttributes().symbolOrderRateThreshold()));

        LOGGER.log(Level.INFO, "[Session {0}] Handler created for {1}", new Object[]{
                session.getConnectionId(),
                socket.getRemoteSocketAddress()
        });
    }

    @Override
    public void run() {
        Thread processor = null;
        try {
            initialize();
            processor = Thread.ofVirtual()
                    .name("boe-processor-" + session.getConnectionId())
                    .start(this::processLoop);
            readLoop();
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Handler error");
        } finally {
            readerDone = true;
            Sockets.join(processor);
            running = false;
            gate.close();
            cleanup();
        }
    }

    private void initialize() throws IOException {
        inputStream = socket.getInputStream();
        running = true;
        outbound.start(socket.getOutputStream(), "boe-writer-" + session.getConnectionId());

        session.setState(SessionState.CONNECTED);

        LOGGER.log(Level.INFO, "[Session {0}] Initialized - Ready to receive messages", session.getConnectionId());
        LOGGER.log(Level.INFO, "[Session {0}] Waiting for login request...", session.getConnectionId());
    }

    private void readLoop() {
        while (running) {
            try {
                gate.awaitReadable();
                if (!running) break;

                BoeMessage message = serializer.deserialize(inputStream);
                session.incrementMessagesReceived();
                session.markInbound();
                healthMetrics.recordBytesReceived(message.getLength());

                if (gate.onRead()) {
                    LOGGER.log(Level.WARNING, "[Session {0}] {1} unacknowledged messages - pausing socket reads",
                            new Object[]{session.getConnectionId(), gate.unacknowledged()});
                }
                if (message.getMessageType() == MessageType.LOGIN_REQUEST.wireValue()) replayInProgress = true;
                inbound.add(new Inbound(message, replayInProgress));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (SocketException e) {
                if (running) {
                    errorHandler.handleError(session.getConnectionId(), "Socket error", e);
                    LOGGER.log(Level.INFO, "[Session {0}] Client disconnected", session.getConnectionId());
                }
                break;
            } catch (IOException e) {
                if (running) errorHandler.handleError(session.getConnectionId(), "IO error reading message", e);

                break;
            }
        }
    }

    private void processLoop() {
        while (running) {
            Inbound message;
            try {
                message = inbound.poll(100, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (message == null) {
                if (readerDone) break;
                if (!session.isAuthenticated() && System.nanoTime() - loginDeadline >= 0) {
                    LOGGER.log(Level.WARNING, "[Session {0}] No complete Login Request in time, disconnecting", session.getConnectionId());
                    break;
                }
                continue;
            }

            try {
                handleInbound(message.message(), message.receivedDuringReplay());
            } catch (Exception e) {
                errorHandler.handleError(session.getConnectionId(), "Error processing message", e);
                LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Unexpected error");
            } finally {
                if (gate.onAcknowledged()) {
                    LOGGER.log(Level.INFO, "[Session {0}] {1} unacknowledged messages - resuming socket reads",
                            new Object[]{session.getConnectionId(), gate.unacknowledged()});
                }
            }

            if (errorHandler.shouldTerminateConnection(session.getConnectionId())) {
                LOGGER.log(Level.SEVERE, "[Session {0}] Too many errors - terminating", session.getConnectionId());
                break;
            }
        }

        running = false;
        gate.close();
        Sockets.shutdownInput(socket);
    }

    private void handleInbound(BoeMessage message, boolean receivedDuringReplay) {
        MessageValidator.ValidationResult validation = MessageValidator.validate(message);
        if (message == null || !validation.isValid()) {
            LOGGER.log(Level.WARNING, "[Session {0}] Invalid message: {1}", new Object[]{
                    session.getConnectionId(),
                    validation.getMessage()
            });
            errorHandler.handleError(session.getConnectionId(), "Message validation", new IllegalArgumentException(validation.getMessage()));
            return;
        }

        if (LOGGER.isLoggable(Level.FINE)) {
            LOGGER.log(Level.FINE, "[Session {0}] ← Received {1} (length: {2} bytes)", new Object[]{
                    session.getConnectionId(),
                    BoeMessageFactory.getMessageTypeName(message.getMessageType()),
                    message.getLength()
            });
        }

        processMessage(message, receivedDuringReplay);
    }

    private void processMessage(BoeMessage message, boolean receivedDuringReplay) {
        byte messageType = message.getMessageType();

        if (messageType == MessageType.LOGIN_REQUEST.wireValue()) {
            if (session.isAuthenticated()) {
                logoutForProtocolViolation("Login Request already accepted on this connection");
                return;
            }
            LoginRequestMessage request;
            try {
                request = LoginRequestMessage.parseFromBytes(message.getData());
            } catch (IllegalArgumentException e) {
                rejectLogin(null, LoginResponseMessage.STATUS_INVALID_STRUCTURE, e.getMessage());
                return;
            }
            handleLoginRequest(request);
            return;
        }

        if (!session.isAuthenticated()) {
            logoutForProtocolViolation(String.format("Login Request must be the first message (got 0x%02X)", messageType));
            return;
        }

        String unsupported = unsupportedMessageType(messageType);
        if (unsupported != null) {
            logoutForProtocolViolation(unsupported);
            return;
        }

        try {
            BoeProtocolMessage specificMessage = BoeMessageFactory.createMessage(message);

            switch (specificMessage) {
                case null -> logoutForProtocolViolation(String.format("Malformed message type 0x%02X (%s)",
                        messageType, MessageType.fromByte(messageType)));
                case SessionMessage sessionMessage -> handleSessionMessage(sessionMessage);
                case ApplicationMessage applicationMessage -> {
                    rateLimiter.acquire(session.getConnectionId());
                    handleApplicationMessage(applicationMessage, receivedDuringReplay);
                }
                default -> LOGGER.log(Level.WARNING, "[Session {0}] Unhandled message type: {1}", new Object[]{
                        session.getConnectionId(),
                        specificMessage.getClass().getSimpleName()
                });
            }
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Error processing message type 0x" + String.format("%02X", messageType));
        }
    }

    private void handleSessionMessage(SessionMessage message) {
        switch (message) {
            case LogoutRequestMessage logoutRequestMessage -> handleLogoutRequest(logoutRequestMessage);
            case ClientHeartbeatMessage clientHeartbeatMessage -> handleClientHeartbeat(clientHeartbeatMessage);
            default -> LOGGER.log(Level.WARNING, "[Session {0}] Unsupported inbound session message: {1}", new Object[]{
                    session.getConnectionId(),
                    message.getClass().getSimpleName()
            });
        }
    }

    private void handleApplicationMessage(ApplicationMessage message, boolean receivedDuringReplay) {
        BoeSessionState state = sessionState;
        if (state != null) {
            int sequenceNumber = inboundSequenceOf(message);
            if (state.checkInbound(sequenceNumber) == BoeSessionState.InboundCheck.BACKWARD) {
                logoutForProtocolViolation("Sequence number " + Integer.toUnsignedString(sequenceNumber)
                        + " is not above last processed " + Integer.toUnsignedString(state.lastProcessedInbound()));
                return;
            }
            if (message instanceof QuoteUpdateMessage quoteUpdate) {
                sendQuoteUpdateRejected(quoteUpdate.getQuoteUpdateID());
                return;
            }
        }

        orderEntry.submit(message, inboundMatchingUnitOf(message), receivedDuringReplay);
    }

    private void handleLoginRequest(LoginRequestMessage request) {
        LOGGER.log(Level.INFO, "[Session {0}] Processing login request: user=''{1}'', sessionSubID=''{2}''", new Object[]{
                session.getConnectionId(),
                request.getUsername(),
                request.getSessionSubID()
        });

        if (request.getMatchingUnit() != 0 || request.getSequenceNumber() != 0) {
            rejectLogin(request, LoginResponseMessage.STATUS_INVALID_STRUCTURE,
                    "MatchingUnit and SequenceNumber must be 0 in a Login Request");
            return;
        }

        String bitfieldError = ReturnBitfieldRules.validate(request.getReturnBitfields());
        if (bitfieldError != null) {
            rejectLogin(request, LoginResponseMessage.STATUS_INVALID_BITFIELD, bitfieldError);
            return;
        }
        if ((portAttributes.doneForDayRestatements() || portAttributes.carriedOrderRestatements())
                && !requestsLiquidityIndicators(request.getReturnBitfields())) {
            rejectLogin(request, LoginResponseMessage.STATUS_INVALID_BITFIELD, "Order Ack must return Base and Sub LiquidityIndicator");
            return;
        }

        session.setUsername(request.getUsername());
        session.setSessionSubID(request.getSessionSubID());
        session.setReturnBitfields(request.getReturnBitfields());

        String sessionKey = BoeSessionRegistry.keyOf(BoeDialect.V2, request.getUsername(), request.getSessionSubID());
        AuthenticationResult authResult = authService.authenticate(request.getUsername(), request.getPassword(), sessionKey);
        if (!authResult.isAccepted()) {
            rejectLogin(request, authResult.toLoginResponseStatusByte(), authResult.message());
            return;
        }
        authSessionKey = sessionKey;

        BoeSessionState state = sessionManager.getSessionStates().bind(BoeDialect.V2, request.getUsername(), request.getSessionSubID(), BoeV2EventEncoder.NO_RETURN_FIELDS);
        UnitSequences units = request.getUnitSequences();

        String unitError = validateUnitSequences(units, state);
        if (unitError != null) {
            endAuthSession();
            byte status = unitError.startsWith("Sequence ahead")
                    ? LoginResponseMessage.STATUS_SEQUENCE_AHEAD
                    : LoginResponseMessage.STATUS_INVALID_UNIT;
            rejectLogin(request, status, unitError);
            return;
        }

        state.setEventEncoder(new BoeV2EventEncoder(request.getReturnBitfields()));
        int replayAfter = replayStartFor(units);

        state.lock();
        try {
            sessionState = state;
            session.setBoeSessionKey(state.key());
            session.setState(SessionState.AUTHENTICATED);
            state.attach(this);
            sessionManager.registerUsername(this, request.getUsername());

            sendMessage(new LoginResponseMessage(
                    LoginResponseMessage.STATUS_ACCEPTED,
                    authResult.message(),
                    state.lastProcessedInbound(),
                    Map.of((int) BoeSessionState.MATCHING_UNIT, state.lastSentSequence()),
                    units.isNoUnspecifiedUnitReplay(),
                    request.getNumberOfParamGroups(),
                    request.getParamGroupBytes()
            ).toBytes());

            if (portAttributes.carriedOrderRestatements() && state.lastSentSequence() == 0) {
                for (var order : orderManager.carriedOrdersOf(state.key())) state.sendSequenced(state.eventEncoder().carried(order), null);
                replayAfter = 0;
            }
            List<byte[]> missed = replayAfter >= 0 ? state.messagesAfter(replayAfter) : List.of();

            outbound.sendReplay(missed, () -> replayInProgress = false);
            sendMessage(new ReplayCompleteMessage().toBytes());

            LOGGER.log(Level.INFO, "[Session {0}] Login accepted: replayed {1} messages (last sent seq {2}, last received seq {3})",
                    new Object[]{session.getConnectionId(), missed.size(), state.lastSentSequence(), state.lastProcessedInbound()});
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Error sending login response or replay");
        } finally {
            state.unlock();
        }

        heartbeatMonitor.start();
        sessionManager.getStatistics().incrementSuccessfulLogins();
    }

    private String validateUnitSequences(UnitSequences units, BoeSessionState state) {
        for (Map.Entry<Integer, Integer> unit : units.lastReceivedByUnit().entrySet()) {
            int unitNumber = unit.getKey();
            int lastReceived = unit.getValue();
            if (unitNumber != BoeSessionState.MATCHING_UNIT) {
                if (lastReceived != 0) return "Invalid unit " + unitNumber + " (only unit " + BoeSessionState.MATCHING_UNIT + " exists)";
            } else if (Integer.compareUnsigned(lastReceived, state.lastSentSequence()) > 0) {
                return "Sequence ahead: unit " + unitNumber + " last received " + Integer.toUnsignedString(lastReceived)
                        + " but highest sent is " + state.lastSentSequence();
            }
        }
        return null;
    }

    // -1 = no replay
    private int replayStartFor(UnitSequences units) {
        if (!units.isPresent()) return 0;
        Integer lastReceived = units.lastReceivedByUnit().get((int) BoeSessionState.MATCHING_UNIT);
        if (lastReceived != null) return lastReceived;
        return units.isNoUnspecifiedUnitReplay() ? -1 : 0;
    }

    private void rejectLogin(LoginRequestMessage request, byte status, String text) {
        try {
            sendMessage(new LoginResponseMessage(
                    status,
                    text,
                    0,
                    Map.of(),
                    request != null && request.getUnitSequences().isNoUnspecifiedUnitReplay(),
                    request != null ? request.getNumberOfParamGroups() : 0,
                    request != null ? request.getParamGroupBytes() : new byte[0]
            ).toBytes());
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Error sending LoginResponse");
        }
        replayInProgress = false;
        session.setState(SessionState.ERROR);
        sessionManager.getStatistics().incrementFailedLogins();
        LOGGER.log(Level.WARNING, "[Session {0}] Login rejected ({1}): {2}", new Object[]{
                session.getConnectionId(), (char) status, text
        });
        running = false;
    }

    private void handleLogoutRequest(LogoutRequestMessage request) {
        LOGGER.log(Level.INFO, "[Session {0}] Processing logout request", session.getConnectionId());
        warnIfSessionHeaderNotZero("LogoutRequest", request.getMatchingUnit(), request.getSequenceNumber());

        sendLogout(LogoutResponseMessage.REASON_USER_REQUESTED, "Logout successful");
    }

    public void logoutForHeartbeatTimeout() {
        sendLogout(LogoutResponseMessage.REASON_PROTOCOL_VIOLATION, "Heartbeat timeout");
    }

    @Override
    public void logoutAndClose(byte reason, String text) {
        sendLogout(reason, text);
        Sockets.shutdownInput(socket);
    }

    private void logoutForProtocolViolation(String text) {
        LOGGER.log(Level.WARNING, "[Session {0}] Protocol violation - logging out: {1}",
                new Object[]{session.getConnectionId(), text});
        sendLogout(LogoutResponseMessage.REASON_PROTOCOL_VIOLATION, text);
    }

    private void sendLogout(byte reason, String text) {
        session.setState(SessionState.DISCONNECTING);
        heartbeatMonitor.stop();

        BoeSessionState state = sessionState;
        if (state != null) state.lock();
        try {
            outbound.sendLast(new LogoutResponseMessage(
                    reason,
                    text,
                    state != null ? state.lastProcessedInbound() : 0,
                    state != null ? Map.of((int) BoeSessionState.MATCHING_UNIT, state.lastSentSequence()) : Map.of()
            ).toBytes());
            LOGGER.log(Level.INFO, "[Session {0}] → Sent Logout ({1})", new Object[]{session.getConnectionId(), (char) reason});
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Error sending Logout");
        } finally {
            if (state != null) state.unlock();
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

    private void handleClientHeartbeat(ClientHeartbeatMessage heartbeat) {
        LOGGER.log(Level.FINE, "[Session {0}] Client heartbeat received", session.getConnectionId());
        warnIfSessionHeaderNotZero("ClientHeartbeat", heartbeat.getMatchingUnit(), heartbeat.getSequenceNumber());
        session.updateHeartbeatReceived();
    }

    private void warnIfSessionHeaderNotZero(String messageName, byte matchingUnit, int sequenceNumber) {
        if (matchingUnit != 0 || sequenceNumber != 0) {
            LOGGER.log(Level.WARNING, "[Session {0}] {1} should have MatchingUnit 0 and SequenceNumber 0, got {2} / {3}",
                    new Object[]{session.getConnectionId(), messageName, matchingUnit, Integer.toUnsignedString(sequenceNumber)});
        }
    }

    private static int inboundMatchingUnitOf(ApplicationMessage message) {
        return switch (message) {
            case NewOrderMessage m -> m.getMatchingUnit();
            case CancelOrderMessage m -> m.getMatchingUnit();
            case ModifyOrderMessage m -> m.getMatchingUnit();
            case PurgeOrdersMessage m -> m.getMatchingUnit();
            case ResetRiskMessage m -> m.getMatchingUnit();
            default -> 0;
        };
    }

    private static int inboundSequenceOf(ApplicationMessage message) {
        return switch (message) {
            case NewOrderMessage m -> m.getSequenceNumber();
            case CancelOrderMessage m -> m.getSequenceNumber();
            case ModifyOrderMessage m -> m.getSequenceNumber();
            case QuoteUpdateMessage m -> m.getSequenceNumber();
            case PurgeOrdersMessage m -> m.getSequenceNumber();
            case ResetRiskMessage m -> m.getSequenceNumber();
            default -> 0;
        };
    }

    private static boolean requestsLiquidityIndicators(ReturnBitfields returnBitfields) {
        byte[] mask = returnBitfields.maskFor(OrderAcknowledgmentMessage.MESSAGE_TYPE);
        return mask != null && mask.length >= 7 && (mask[4] & 0x40) != 0 && (mask[6] & 0x01) != 0;
    }

    private static String unsupportedMessageType(byte messageType) {
        MessageType type;
        try {
            type = MessageType.fromByte(messageType);
        } catch (IllegalArgumentException e) {
            return String.format("Unknown message type 0x%02X", messageType);
        }
        if (!type.isMemberToCboe()) return String.format("Cboe-only message type 0x%02X (%s)", messageType, type);
        if (!BoeMessageFactory.isRequest(messageType)) return String.format("Unsupported message type 0x%02X (%s)", messageType, type);
        return null;
    }

    @Override
    public void sendSequenced(IntFunction<byte[]> encoder) throws IOException {
        BoeSessionState state = sessionState;
        if (state == null) throw new IllegalStateException("Sequenced message before login on session " + session.getConnectionId());
        state.sendSequenced(encoder, session.isAuthenticated() ? this::sendMessage : null);
    }

    @Override
    public void sendMessage(byte[] messageBytes) throws IOException {
        outbound.send(messageBytes);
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
            if (running) LOGGER.log(Level.WARNING, "[Session {0}] Disconnecting the member: {1}", new Object[]{session.getConnectionId(), reason});
            running = false;
            gate.close();
            Sockets.close(socket);
        }
    }

    private void sendQuoteUpdateRejected(String quoteUpdateID) {
        try {
            awaitOutboundRoom();
            sendMessage(new QuoteUpdateRejectedMessage(quoteUpdateID, QuoteUpdateRejectedMessage.REASON_NOT_ENABLED_FOR_QUOTES).toBytes());
            LOGGER.log(Level.INFO, "[Session {0}] → Sent QuoteUpdateRejected: {1}", new Object[]{session.getConnectionId(), quoteUpdateID});
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Error sending QuoteUpdateRejected");
        }
    }

    private void cleanup() {
        running = false;

        if (heartbeatMonitor != null) heartbeatMonitor.shutdown();
        BoeSessionState state = sessionState;
        try {
            if (state != null) {
                state.detach(this);
                if (orderManager != null) orderManager.cancelOnDisconnect(state.key());
            }
        } finally {
            endAuthSession();
        }

        errorHandler.clearConnectionStats(session.getConnectionId());
        rateLimiter.clearConnection(session.getConnectionId());

        LOGGER.log(Level.INFO, "[Session {0}] Cleaning up connection...", session.getConnectionId());
        LOGGER.log(Level.INFO, "[Session {0}] Statistics: Received={1}, Sent={2}, Duration={3}s", new Object[]{
                session.getConnectionId(),
                session.getMessagesReceived(),
                session.getMessagesSent(),
                java.time.Duration.between(
                        session.getCreatedAt(),
                        java.time.Instant.now()).getSeconds()
        });

        outbound.drain();
        Sockets.close(socket);

        session.setState(SessionState.DISCONNECTED);
        LOGGER.log(Level.INFO, "[Session {0}] Connection closed", session.getConnectionId());
    }

    @Override
    public ClientSession getSession() {
        return session;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public void stop() {
        running = false;
    }
}
