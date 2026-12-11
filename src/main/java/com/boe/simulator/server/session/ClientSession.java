package com.boe.simulator.server.session;

import com.boe.simulator.protocol.message.SessionState;
import com.boe.simulator.protocol.message.ReturnBitfields;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

public class ClientSession {
    private final int connectionId;
    private final String remoteAddress;
    private final Instant createdAt;

    private String username;
    private String sessionSubID;
    private boolean openOrderLimitLifted;
    private volatile String boeSessionKey;
    private volatile ReturnBitfields returnBitfields;

    private volatile SessionState state;

    private volatile Instant lastHeartbeatSent;
    private volatile Instant lastHeartbeatReceived;
    private volatile long lastInboundNanos = System.nanoTime();
    private volatile long lastOutboundNanos = System.nanoTime();

    private final AtomicInteger messagesReceived;
    private final AtomicInteger messagesSent;

    public ClientSession(int connectionId, String remoteAddress) {
        this.connectionId = connectionId;
        this.remoteAddress = remoteAddress;
        this.createdAt = Instant.now();
        this.state = SessionState.CONNECTED;
        this.returnBitfields = ReturnBitfields.empty();
        this.messagesReceived = new AtomicInteger(0);
        this.messagesSent = new AtomicInteger(0);
    }

    public void incrementMessagesReceived() {
        messagesReceived.incrementAndGet();
    }

    public void incrementMessagesSent() {
        messagesSent.incrementAndGet();
    }

    public int getMessagesReceived() {
        return messagesReceived.get();
    }

    public int getMessagesSent() {
        return messagesSent.get();
    }

    public void markInbound() {
        this.lastInboundNanos = System.nanoTime();
    }

    public void markOutbound() {
        this.lastOutboundNanos = System.nanoTime();
    }

    public long nanosSinceInbound() {
        return System.nanoTime() - lastInboundNanos;
    }

    public long nanosSinceOutbound() {
        return System.nanoTime() - lastOutboundNanos;
    }

    public void updateHeartbeatSent() {
        this.lastHeartbeatSent = Instant.now();
    }

    public void updateHeartbeatReceived() {
        this.lastHeartbeatReceived = Instant.now();
    }

    public boolean isAuthenticated() {
        return state == SessionState.AUTHENTICATED || state == SessionState.ACTIVE;
    }

    public boolean isActive() {
        return state == SessionState.ACTIVE;
    }

    public void terminate() {
        state = SessionState.DISCONNECTED;
    }

    public int getConnectionId() { return connectionId; }
    public String getRemoteAddress() { return remoteAddress; }
    public Instant getCreatedAt() { return createdAt; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getSessionSubID() { return sessionSubID; }
    public void setSessionSubID(String sessionSubID) { this.sessionSubID = sessionSubID; }
    public boolean isOpenOrderLimitLifted() { return openOrderLimitLifted; }
    public void liftOpenOrderLimit() { openOrderLimitLifted = true; }

    public String getBoeSessionKey() { return boeSessionKey; }
    public void setBoeSessionKey(String boeSessionKey) { this.boeSessionKey = boeSessionKey; }
    public ReturnBitfields getReturnBitfields() { return returnBitfields; }
    public void setReturnBitfields(ReturnBitfields returnBitfields) {
        this.returnBitfields = returnBitfields != null ? returnBitfields : ReturnBitfields.empty();
    }
    public SessionState getState() { return state; }
    public void setState(SessionState state) { this.state = state; }
    public Instant getLastHeartbeatSent() { return lastHeartbeatSent; }
    public Instant getLastHeartbeatReceived() { return lastHeartbeatReceived; }

    @Override
    public String toString() {
        return "ClientSession{" +
                "id=" + connectionId +
                ", user='" + username + '\'' +
                ", sessionSubID='" + sessionSubID + '\'' +
                ", state=" + state +
                ", remote=" + remoteAddress +
                ", msgRx=" + messagesReceived.get() +
                ", msgTx=" + messagesSent.get() +
                '}';
    }
}
