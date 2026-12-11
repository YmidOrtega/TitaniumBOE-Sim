package com.boe.simulator.server.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.order.Order;

class OrderBookWriterPriorityTest {

    private static Order order(long id) {
        Order order = Order.builder().clOrdID("O" + id).orderID(id).side(Side.BUY).price(new BigDecimal("99.00"))
                .orderQty(10).symbol("AAPL").ordType(OrdType.LIMIT).username("u").build();
        order.acknowledge();
        return order;
    }

    @Test
    void aWaitingWriter_goesBeforeReadersThatArriveAfterIt() throws Exception {
        OrderBook book = new OrderBook("AAPL");
        Order resting = spy(order(1));
        CountDownLatch readerInside = new CountDownLatch(1);
        CountDownLatch releaseReader = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(call -> {
            if (first.compareAndSet(true, false)) {
                readerInside.countDown();
                releaseReader.await();
            }
            return call.callRealMethod();
        }).when(resting).getDisplayQty();
        book.addOrder(resting);
        List<String> finished = new CopyOnWriteArrayList<>();

        Thread holder = Thread.ofPlatform().start(() -> { book.getSnapshot(5); finished.add("first reader"); });
        assertTrue(readerInside.await(5, TimeUnit.SECONDS));
        Thread writer = Thread.ofPlatform().start(() -> { book.addOrder(order(2)); finished.add("writer"); });
        while (writer.getState() != Thread.State.WAITING) Thread.onSpinWait();
        Thread late = Thread.ofPlatform().start(() -> { book.getSnapshot(5); finished.add("late reader"); });

        late.join(200);
        assertTrue(finished.isEmpty(), "The late reader must not slip in ahead of the waiting writer");
        releaseReader.countDown();
        for (Thread t : List.of(holder, writer, late)) t.join(5_000);

        assertEquals("writer", finished.get(1));
        assertEquals("late reader", finished.get(2));
        assertEquals(2, book.size());
    }
}
