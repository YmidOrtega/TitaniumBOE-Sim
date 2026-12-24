package com.boe.simulator.server.connection;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Everything one connection has yet to write, and the only thread that writes it. Enqueuing never waits for the
 * socket, so whoever delivers an event (a matching thread holds the symbol lock) never waits for a slow member.
 * The spec does not say what to do with a member that stops reading; here it is disconnected when the queue fills
 * up or one write takes longer than the timeout, and it recovers its sequenced messages by replay.
 */
final class OutboundQueue {

    interface Listener {
        void written(int bytes);

        /** Runs on the thread that found the problem, maybe under a symbol lock: it must not block. */
        void aborted(String reason);
    }

    private record Item(List<byte[]> messages, Runnable afterwards) {}

    private final int capacity;
    private final long writeTimeoutNanos;
    private final Listener listener;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final ArrayDeque<Item> items = new ArrayDeque<>();

    private boolean busy;
    private long writingSince;
    private boolean closing;
    private boolean aborted;

    OutboundQueue(int capacity, long writeTimeoutMillis, Listener listener) {
        this.capacity = capacity;
        this.writeTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(writeTimeoutMillis);
        this.listener = listener;
    }

    void start(OutputStream out, String threadName) {
        Thread.ofVirtual().name(threadName).start(() -> writeLoop(out));
    }

    void send(byte[] message) throws IOException {
        enqueue(new Item(List.of(message), null), false);
    }

    /** Nothing is accepted after this message. */
    void sendLast(byte[] message) throws IOException {
        enqueue(new Item(List.of(message), null), true);
    }

    /** Takes one place whatever its length: the journal already holds these bytes. */
    void sendReplay(List<byte[]> messages, Runnable afterwards) throws IOException {
        enqueue(new Item(messages, afterwards), false);
    }

    private void enqueue(Item item, boolean last) throws IOException {
        String problem = null;
        lock.lock();
        try {
            if (closing || aborted) throw new IOException("Connection is closing");
            if (stalled()) problem = stallReason();
            else if (items.size() >= capacity) problem = capacity + " messages waiting to be read";
            else {
                items.add(item);
                closing = last;
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
        if (problem != null) {
            abort(problem);
            throw new IOException("Disconnected: " + problem);
        }
    }

    /**
     * Holds a member's own requests until it has read enough of their answers, which in turn pauses its socket reads.
     * Only for the thread that processes this connection, and never under a lock.
     */
    void awaitRoom() {
        awaitWhile(() -> !closing && items.size() >= Math.max(1, capacity / 2));
    }

    /** Refuses new messages and waits for the queued ones to go out, or for the write timeout. */
    void drain() {
        lock.lock();
        try {
            closing = true;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        awaitWhile(() -> busy || !items.isEmpty());
    }

    boolean isIdle() {
        lock.lock();
        try {
            return !busy && items.isEmpty();
        } finally {
            lock.unlock();
        }
    }

    private void awaitWhile(java.util.function.BooleanSupplier pending) {
        lock.lock();
        try {
            while (!aborted && pending.getAsBoolean() && !stalled()) {
                changed.awaitNanos(busy ? writeTimeoutNanos - (System.nanoTime() - writingSince) + 1 : writeTimeoutNanos);
            }
            if (aborted || !pending.getAsBoolean()) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } finally {
            lock.unlock();
        }
        abort(stallReason());
    }

    private boolean stalled() {
        return busy && System.nanoTime() - writingSince > writeTimeoutNanos;
    }

    private String stallReason() {
        return "nothing read for " + TimeUnit.NANOSECONDS.toMillis(writeTimeoutNanos) + " ms";
    }

    private void abort(String reason) {
        lock.lock();
        try {
            if (aborted) return;
            aborted = true;
            items.clear();
            changed.signalAll();
        } finally {
            lock.unlock();
        }
        listener.aborted(reason);
    }

    private void writeLoop(OutputStream out) {
        try {
            for (Item item = next(); item != null; item = next()) {
                for (byte[] message : item.messages()) {
                    if (!beginWrite()) return;
                    out.write(message);
                    out.flush();
                    listener.written(message.length);
                }
                if (item.afterwards() != null) item.afterwards().run();
            }
        } catch (IOException e) {
            abort("write failed: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abort("writer interrupted");
        }
    }

    private Item next() throws InterruptedException {
        lock.lock();
        try {
            busy = false;
            changed.signalAll();
            while (items.isEmpty() && !closing && !aborted) changed.await();
            Item item = items.poll();
            if (item != null) {
                busy = true;
                writingSince = System.nanoTime();
            }
            return item;
        } finally {
            lock.unlock();
        }
    }

    private boolean beginWrite() {
        lock.lock();
        try {
            writingSince = System.nanoTime();
            return !aborted;
        } finally {
            lock.unlock();
        }
    }
}
