package com.boe.simulator.api.websocket.session;

import io.javalin.websocket.WsContext;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class WebSocketSession {

    private final String sessionId;
    private final WsContext context;
    private final String username;
    private final Set<String> subscribedSymbols;
    private volatile long lastActivity;

    public WebSocketSession(String sessionId, WsContext context, String username) {
        this.sessionId = sessionId;
        this.context = context;
        this.username = username;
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

    // Getters
    public String getSessionId() { return sessionId; }
    public WsContext getContext() { return context; }
    public String getUsername() { return username; }
}