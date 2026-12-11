package com.boe.simulator.server.session;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.IntFunction;

import com.boe.simulator.server.order.OrderEventEncoder;

public final class BoeSessionState {
    public static final byte MATCHING_UNIT = 1;

    @FunctionalInterface
    public interface Writer {
        void write(byte[] bytes) throws IOException;
    }

    public enum InboundCheck { ACCEPTED, UNSEQUENCED, BACKWARD }

    private final String key;
    private final String username;
    private final String sessionSubID;
    private final ReentrantLock lock = new ReentrantLock();
    private final List<byte[]> journal = new ArrayList<>();

    private int lastProcessedInbound;
    private volatile OrderEventEncoder eventEncoder;
    private final AtomicReference<BoeConnection> connection = new AtomicReference<>();

    BoeSessionState(String key, String username, String sessionSubID, OrderEventEncoder eventEncoder) {
        this.key = key;
        this.username = username;
        this.sessionSubID = sessionSubID;
        this.eventEncoder = eventEncoder;
    }

    public void sendSequenced(IntFunction<byte[]> encoder, Writer writer) throws IOException {
        lock.lock();
        try {
            byte[] bytes = encoder.apply(journal.size() + 1);
            journal.add(bytes);
            if (writer != null) writer.write(bytes);
        } finally {
            lock.unlock();
        }
    }

    /** Sends to the connected port, or only journals for the replay when the session is disconnected. */
    public void deliver(IntFunction<byte[]> encoder) throws IOException {
        BoeConnection live = connection.get();
        if (live != null && live.isRunning()) live.sendSequenced(encoder);
        else sendSequenced(encoder, null);
    }

    public void attach(BoeConnection live) { connection.set(live); }

    public void detach(BoeConnection live) {
        connection.compareAndSet(live, null);
    }

    public boolean isConnected() {
        BoeConnection live = connection.get();
        return live != null && live.isRunning();
    }

    public InboundCheck checkInbound(int sequenceNumber) {
        lock.lock();
        try {
            if (sequenceNumber == 0) return InboundCheck.UNSEQUENCED;
            if (Integer.compareUnsigned(sequenceNumber, lastProcessedInbound) <= 0) return InboundCheck.BACKWARD;
            lastProcessedInbound = sequenceNumber;
            return InboundCheck.ACCEPTED;
        } finally {
            lock.unlock();
        }
    }

    public List<byte[]> messagesAfter(int lastReceived) {
        lock.lock();
        try {
            if (lastReceived >= journal.size()) return List.of();
            return List.copyOf(journal.subList(Math.max(lastReceived, 0), journal.size()));
        } finally {
            lock.unlock();
        }
    }

    public void lock() { lock.lock(); }
    public void unlock() { lock.unlock(); }

    public int lastSentSequence() {
        lock.lock();
        try {
            return journal.size();
        } finally {
            lock.unlock();
        }
    }

    public int lastProcessedInbound() {
        lock.lock();
        try {
            return lastProcessedInbound;
        } finally {
            lock.unlock();
        }
    }

    public OrderEventEncoder eventEncoder() { return eventEncoder; }
    public void setEventEncoder(OrderEventEncoder eventEncoder) { this.eventEncoder = eventEncoder; }

    public String key() { return key; }
    public String getUsername() { return username; }
    public String getSessionSubID() { return sessionSubID; }
}
