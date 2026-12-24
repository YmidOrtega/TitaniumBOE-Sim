package com.boe.simulator.api.websocket;

import com.boe.simulator.api.websocket.dto.*;
import com.boe.simulator.api.websocket.session.WebSocketSession;
import com.boe.simulator.server.matching.OrderBook;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.javalin.websocket.WsContext;
import org.eclipse.jetty.websocket.api.Callback;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public class WebSocketService {
    private static final Logger LOGGER = Logger.getLogger(WebSocketService.class.getName());

    private static final long IDLE_TIMEOUT_MILLIS = 300_000; // 5 minutes
    static final int MAX_PENDING_MESSAGES = 1_024;
    private static final long CLEANUP_INTERVAL_SECONDS = 60;

    private final Map<String, WebSocketSession> sessions;
    private final ObjectMapper objectMapper;
    private ScheduledExecutorService cleanupScheduler;

    /**
     * Everything leaves the matching path, which holds the symbol lock: one virtual thread publishes it, in order.
     * For books, matching only marks the symbol and the thread publishes its top of book. Changes that land
     * before it publishes fold into one update; each update is the full top of book, so folding loses no state.
     * Trades and order statuses are never folded.
     */
    private record PendingBook(OrderBook book, int depth) {}
    private final Map<String, PendingBook> pendingBooks = new ConcurrentHashMap<>();
    private final ExecutorService feed =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().name("ws-feed").factory());

    public WebSocketService() {
        this.sessions = new ConcurrentHashMap<>();
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
    }

    public void addSession(String sessionId, WsContext ctx) {
        ctx.session.setMaxOutgoingFrames(MAX_PENDING_MESSAGES);
        WebSocketSession session = new WebSocketSession(sessionId, ctx);
        sessions.put(sessionId, session);

        LOGGER.log(Level.INFO, "WebSocket session added: {0} (total: {1})",
                new Object[]{sessionId, sessions.size()});
    }

    /** The caller has checked the credentials: from here on this session gets the order updates of that user. */
    public void logIn(String sessionId, String username) {
        WebSocketSession session = sessions.get(sessionId);
        if (session != null) session.logIn(username);
    }

    public void removeSession(String sessionId) {
        WebSocketSession removed = sessions.remove(sessionId);
        if (removed != null) {
            LOGGER.log(Level.INFO, "WebSocket session removed: {0} (total: {1})",
                    new Object[]{sessionId, sessions.size()});
        }
    }

    public void recordActivity(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        if (session != null) session.updateActivity();
    }

    public void subscribe(String sessionId, String symbol) {
        WebSocketSession session = sessions.get(sessionId);
        if (session != null) {
            session.subscribe(symbol);
            LOGGER.log(Level.FINE, "Session {0} subscribed to {1}",
                    new Object[]{sessionId, symbol});
        }
    }

    public void unsubscribe(String sessionId, String symbol) {
        WebSocketSession session = sessions.get(sessionId);
        if (session != null) {
            session.unsubscribe(symbol);
            LOGGER.log(Level.FINE, "Session {0} unsubscribed from {1}",
                    new Object[]{sessionId, symbol});
        }
    }

    public void broadcastOrderBookUpdate(String symbol, OrderBook orderBook, int depth) {
        if (!hasSubscribers(symbol)) return;
        if (pendingBooks.put(symbol, new PendingBook(orderBook, depth)) == null) {
            publish(() -> publishBook(symbol));
        }
    }

    private void publish(Runnable update) {
        try {
            feed.execute(() -> {
                try {
                    update.run();
                } catch (RuntimeException e) {
                    LOGGER.log(Level.WARNING, "Failed to publish to the feed", e);
                }
            });
        } catch (RejectedExecutionException stopped) {
            LOGGER.log(Level.FINE, "The feed has stopped");
        }
    }

    private void publishBook(String symbol) {
        PendingBook pending = pendingBooks.remove(symbol);
        if (pending == null) return;
        broadcastToSymbol(symbol, createOrderBookMessage(symbol, pending.book(), pending.depth()));
    }

    private boolean hasSubscribers(String symbol) {
        for (WebSocketSession session : sessions.values()) {
            if (session.isSubscribedTo(symbol)) return true;
        }
        return false;
    }

    public void broadcastTrade(Trade trade) {
        if (!hasSubscribers(trade.getSymbol())) return;
        TradeUpdateMessage message = new TradeUpdateMessage(trade);
        publish(() -> broadcastToSymbol(trade.getSymbol(), message));
    }

    /** Orders are private: only their owner's logged-in sessions see them, never the symbol's subscribers. */
    public void broadcastOrderStatus(Order order) {
        String owner = order.getUsername();
        if (owner == null || sessions.values().stream().noneMatch(session -> owner.equals(session.getUsername()))) return;
        OrderStatusUpdateMessage message = new OrderStatusUpdateMessage(order); // now: the order keeps changing
        publish(() -> broadcastToUser(owner, message));
    }

    private void broadcastToSymbol(String symbol, WebSocketMessage message) {
        sendToAll(sessions.values().stream().filter(session -> session.isSubscribedTo(symbol)).toList(), message);
    }

    private void broadcastToUser(String username, WebSocketMessage message) {
        sendToAll(sessions.values().stream().filter(session -> username.equals(session.getUsername())).toList(), message);
    }

    /** Serializes only when someone will receive it. */
    private void sendToAll(List<WebSocketSession> targets, WebSocketMessage message) {
        if (targets.isEmpty()) return;
        String json = serializeMessage(message);
        if (json == null) return;
        targets.forEach(session -> sendToSession(session, json));
    }

    public void broadcast(WebSocketMessage message) {
        String json = serializeMessage(message);
        if (json == null) return;

        sessions.values().forEach(session -> sendToSession(session, json));
    }

    private void sendToSession(WebSocketSession session, String json) {
        try {
            WsContext ctx = session.getContext();
            if (ctx.session.isOpen()) {
                ctx.session.sendText(json, Callback.from(session::updateActivity, failure -> disconnect(session, failure)));
            } else {
                removeSession(session.getSessionId());
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, e, () -> "Failed to send message to session: " + session.getSessionId());
            removeSession(session.getSessionId());
        }
    }

    /** A client too slow for the feed is cut off, never left with a silent gap in its trades. */
    private void disconnect(WebSocketSession session, Throwable failure) {
        if (sessions.remove(session.getSessionId()) == null) return;
        LOGGER.log(Level.WARNING, "Disconnecting WebSocket session {0}: {1}", new Object[]{session.getSessionId(), failure});
        session.getContext().session.disconnect();
    }

    private String serializeMessage(WebSocketMessage message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to serialize WebSocket message", e);
            return null;
        }
    }

    private OrderBookUpdateMessage createOrderBookMessage(String symbol, OrderBook orderBook, int depth) {
        var snapshot = orderBook.getSnapshot(depth);

        List<OrderBookUpdateMessage.PriceLevel> bids = snapshot.bids().stream()
                .map(level -> new OrderBookUpdateMessage.PriceLevel(
                        level.price(),
                        level.quantity(),
                        level.orderCount()
                ))
                .toList();

        List<OrderBookUpdateMessage.PriceLevel> asks = snapshot.asks().stream()
                .map(level -> new OrderBookUpdateMessage.PriceLevel(
                        level.price(),
                        level.quantity(),
                        level.orderCount()
                ))
                .toList();

        return new OrderBookUpdateMessage(symbol, bids, asks, orderBook.getLastTradePrice());
    }

    public int getActiveSessionCount() {
        return sessions.size();
    }

    public synchronized void startCleanup() {
        if (cleanupScheduler != null) return;
        cleanupScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "WebSocket-Cleanup");
            t.setDaemon(true);
            return t;
        });
        cleanupScheduler.scheduleAtFixedRate(() -> {
            try {
                cleanupInactiveSessions();
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "WebSocket cleanup failed", e);
            }
        }, CLEANUP_INTERVAL_SECONDS, CLEANUP_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    public synchronized void stopCleanup() {
        if (cleanupScheduler == null) return;
        cleanupScheduler.shutdownNow();
        cleanupScheduler = null;
    }

    /** Stops the session cleanup and the feed; updates after this are dropped. */
    public void stop() {
        stopCleanup();
        feed.shutdownNow();
    }

    public int cleanupInactiveSessions() {
        return cleanupInactiveSessions(IDLE_TIMEOUT_MILLIS);
    }

    int cleanupInactiveSessions(long idleMillis) {
        List<WebSocketSession> stale = sessions.values().stream()
                .filter(session -> !session.getContext().session.isOpen() || session.isIdleFor(idleMillis))
                .toList();

        for (WebSocketSession session : stale) {
            WsContext ctx = session.getContext();
            if (ctx.session.isOpen()) {
                try {
                    ctx.closeSession(1001, "Idle timeout");
                } catch (Exception e) {
                    LOGGER.log(Level.FINE, e, () -> "Error closing idle WebSocket session " + session.getSessionId());
                }
            }
            removeSession(session.getSessionId());
        }

        if (!stale.isEmpty()) LOGGER.log(Level.INFO, "Cleaned up {0} inactive WebSocket sessions", stale.size());
        return stale.size();
    }
}