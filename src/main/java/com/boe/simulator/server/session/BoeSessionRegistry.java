package com.boe.simulator.server.session;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import com.boe.simulator.server.order.OrderEventEncoder;

public final class BoeSessionRegistry {
    private final ConcurrentHashMap<String, BoeSessionState> byKey = new ConcurrentHashMap<>();

    public static String keyOf(BoeDialect dialect, String username, String sessionSubID) {
        return dialect + "/" + username + "/" + (sessionSubID != null ? sessionSubID : "");
    }

    public BoeSessionState bind(BoeDialect dialect, String username, String sessionSubID, OrderEventEncoder initialEncoder) {
        String subID = sessionSubID != null ? sessionSubID : "";
        String key = keyOf(dialect, username, subID);
        return byKey.computeIfAbsent(key, k -> new BoeSessionState(key, username, subID, initialEncoder));
    }

    public BoeSessionState get(String key) {
        return key != null ? byKey.get(key) : null;
    }

    public List<BoeSessionState> connected() {
        return byKey.values().stream().filter(BoeSessionState::isConnected).toList();
    }

    public Collection<BoeSessionState> all() {
        return byKey.values();
    }

    public int size() {
        return byKey.size();
    }

    public void clear() {
        byKey.clear();
    }
}
