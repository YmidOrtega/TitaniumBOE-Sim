package com.boe.simulator.server.connection;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class OutboundQueueTest {
    private static final int LONG = 60_000;

    private final List<String> wire = new CopyOnWriteArrayList<>();
    private final CountDownLatch writing = new CountDownLatch(1);
    private final CountDownLatch reads = new CountDownLatch(1);
    private final AtomicReference<String> aborted = new AtomicReference<>();
    private OutboundQueue queue;

    /** The member reads nothing until {@link #reads} opens. */
    private final OutputStream socket = new OutputStream() {
        @Override public void write(int b) { throw new UnsupportedOperationException(); }

        @Override public void write(byte[] bytes) throws IOException {
            writing.countDown();
            try {
                reads.await();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            wire.add(new String(bytes, StandardCharsets.US_ASCII));
        }
    };

    private void open(int capacity, int timeoutMillis) {
        queue = new OutboundQueue(capacity, timeoutMillis, new OutboundQueue.Listener() {
            @Override public void written(int bytes) {}
            @Override public void aborted(String reason) { assertTrue(aborted.compareAndSet(null, reason), "Aborted once"); }
        });
        queue.start(socket, "test-writer");
    }

    @AfterEach
    void release() { reads.countDown(); }

    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.US_ASCII); }

    @Test
    void whatWasQueued_goesOutInOrder_andTheLastMessageClosesTheQueue() throws Exception {
        open(10, LONG);
        queue.send(bytes("ack"));
        queue.send(bytes("fill"));
        queue.sendLast(bytes("logout"));
        assertThrows(IOException.class, () -> queue.send(bytes("late")));

        reads.countDown();
        queue.drain();

        assertEquals(List.of("ack", "fill", "logout"), wire);
        assertNull(aborted.get());
    }

    @Test
    void aFullQueue_disconnectsInsteadOfWaiting() throws Exception {
        open(2, LONG);
        queue.send(bytes("on the socket"));
        writing.await();
        queue.send(bytes("1"));
        queue.send(bytes("2"));

        assertThrows(IOException.class, () -> queue.send(bytes("3")));
        assertEquals("2 messages waiting to be read", aborted.get());
        assertThrows(IOException.class, () -> queue.send(bytes("4")));
    }

    @Test
    void aStalledWrite_disconnectsOnTheNextMessage() throws Exception {
        open(10, 50);
        queue.send(bytes("on the socket"));
        writing.await();
        TimeUnit.MILLISECONDS.sleep(80);

        assertThrows(IOException.class, () -> queue.send(bytes("heartbeat")));
        assertEquals("nothing read for 50 ms", aborted.get());
    }

    @Test
    void drain_givesUpOnAMemberThatNeverReads() throws Exception {
        open(10, 100);
        queue.sendLast(bytes("logout"));

        queue.drain();

        assertEquals("nothing read for 100 ms", aborted.get());
    }

    @Test
    void replay_mayBeLongerThanTheQueue_andFinishesBeforeWhatFollows() throws Exception {
        open(2, LONG);
        AtomicReference<List<String>> atTheEndOfTheReplay = new AtomicReference<>();
        queue.sendReplay(List.of(bytes("1"), bytes("2"), bytes("3"), bytes("4")), () -> atTheEndOfTheReplay.set(List.copyOf(wire)));
        queue.send(bytes("complete"));

        reads.countDown();
        queue.drain();

        assertEquals(List.of("1", "2", "3", "4"), atTheEndOfTheReplay.get());
        assertEquals(List.of("1", "2", "3", "4", "complete"), wire);
        assertNull(aborted.get());
    }

    @Test
    void awaitRoom_holdsTheMembersOwnRequests_untilItReads() throws Exception {
        open(4, LONG);
        queue.send(bytes("on the socket"));
        writing.await();
        assertDoesNotThrow(queue::awaitRoom, "An empty queue has room");
        queue.send(bytes("1"));
        queue.send(bytes("2"));

        CompletableFuture<Void> room = CompletableFuture.runAsync(queue::awaitRoom);
        TimeUnit.MILLISECONDS.sleep(100);
        assertFalse(room.isDone());

        reads.countDown();
        room.get(5, TimeUnit.SECONDS);
        assertNull(aborted.get(), "Slowed down, not disconnected");
    }
}
