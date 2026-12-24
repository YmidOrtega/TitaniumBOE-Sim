package com.boe.simulator.api.websocket;

import com.boe.simulator.api.websocket.dto.*;
import com.boe.simulator.api.websocket.session.WebSocketSession;
import com.boe.simulator.server.matching.OrderBook;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.javalin.websocket.WsContext;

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
    private static final long CLEANUP_INTERVAL_SECONDS = 60;

    private final Map<String, WebSocketSession> sessions;
    private final ObjectMapper objectMapper;
    private ScheduledExecutorService cleanupScheduler;

    /**
     * Book updates leave the matching path: matching only marks the symbol, and one virtual thread publishes
     * its top of book afterwards. Changes that land before it publishes fold into one update; each update is
     * the full top of book, so folding loses no state. Trades and order statuses are never folded.
     */
    private record PendingBook(OrderBook book, int depth) {}
    private final Map<String, PendingBook> pendingBooks = new ConcurrentHashMap<>();
    private final ExecutorService bookFeed =
            Executors.newSingleThreadExecutor(Thread.ofVirtual().name("ws-book-feed").factory());

    public WebSocketService() {
        this.sessions = new ConcurrentHashMap<>();
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
    }

    public void addSession(String sessionId, WsContext ctx) {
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
            try {
                bookFeed.execute(() -> publishBook(symbol));
            } catch (RejectedExecutionException stopped) {
                pendingBooks.remove(symbol);
            }
        }
    }

    private void publishBook(String symbol) {
        PendingBook pending = pendingBooks.remove(symbol);
        if (pending == null) return;
        try {
            broadcastToSymbol(symbol, createOrderBookMessage(symbol, pending.book(), pending.depth()));
        } catch (RuntimeException e) {
            LOGGER.log(Level.WARNING, e, () -> "Failed to publish the book of " + symbol);
        }
    }

    private boolean hasSubscribers(String symbol) {
        for (WebSocketSession session : sessions.values()) {
            if (session.isSubscribedTo(symbol)) return true;
        }
        return false;
    }

    public void broadcastTrade(Trade trade) {
        TradeUpdateMessage message = new TradeUpdateMessage(trade);
        broadcastToSymbol(trade.getSymbol(), message);
    }

    /** Orders are private: only their owner's logged-in sessions see them, never the symbol's subscribers. */
    public void broadcastOrderStatus(Order order) {
        if (order.getUsername() != null) broadcastToUser(order.getUsername(), new OrderStatusUpdateMessage(order));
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
                ctx.send(json);
                session.updateActivity();
            } else {
                removeSession(session.getSessionId());
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, e, () -> "Failed to send message to session: " + session.getSessionId());
            removeSession(session.getSessionId());
        }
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

    /** Stops the session cleanup and the book feed; book updates after this are dropped. */
    public void stop() {
        stopCleanup();
        bookFeed.shutdownNow();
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