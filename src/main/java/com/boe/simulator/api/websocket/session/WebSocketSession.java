package com.boe.simulator.api.websocket.session;

import io.javalin.websocket.WsContext;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class WebSocketSession {
    private final String sessionId;
    private final WsContext context;
    /** null until this connection logs in. */
    private volatile String username;
    private final Set<String> subscribedSymbols;
    private volatile long lastActivity;

    public WebSocketSession(String sessionId, WsContext context) {
        this.sessionId = sessionId;
        this.context = context;
        this.lastActivity = System.currentTimeMillis();
        this.subscribedSymbols = ConcurrentHashMap.newKeySet();
    }

    public void subscribe(String symbol) {
        subscribedSymbols.add(symbol);
        updateActivity();
    }

    public void unsubscribe(String symbol) {
        subscribedSymbols.remove(symbol);
        updateActivity();
    }

    public boolean isSubscribedTo(String symbol) {
        return subscribedSymbols.contains(symbol);
    }

    public void updateActivity() {
        this.lastActivity = System.currentTimeMillis();
    }

    public boolean isIdleFor(long millis) {
        return System.currentTimeMillis() - lastActivity >= millis;
    }

    public String getSessionId() { return sessionId; }
    public WsContext getContext() { return context; }
    public String getUsername() { return username; }
    public void logIn(String username) { this.username = username; }
}