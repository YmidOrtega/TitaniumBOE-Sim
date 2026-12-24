package com.boe.simulator.server.matching;

import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.order.Order;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** A book whose only level comes and goes: a reader sees that price or an empty side, never an exception. */
class OrderBookReadRaceTest {
    private static final BigDecimal PRICE = new BigDecimal("50.00");

    private static Order order(long id, Side side) {
        Order order = Order.builder().clOrdID("C" + id).orderID(id).username("U1").symbol("AAPL").side(side)
                .orderQty(10).price(PRICE).ordType(OrdType.LIMIT).build();
        order.acknowledge();
        return order;
    }

    @Test
    void theBestPrices_canBeReadWhileTheirLevelsAppearAndVanish() throws Exception {
        OrderBook book = new OrderBook("AAPL");
        Order bid = order(1, Side.BUY);
        Order ask = order(2, Side.SELL);
        AtomicBoolean writing = new AtomicBoolean(true);
        CompletableFuture<Void> reader = CompletableFuture.runAsync(() -> {
            while (writing.get()) {
                BigDecimal bestBid = book.getBestBid();
                BigDecimal bestAsk = book.getBestAsk();
                assertTrue(bestBid == null || bestBid == PRICE);
                assertTrue(bestAsk == null || bestAsk == PRICE);
                book.isEmpty();
            }
        });

        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < end && !reader.isDone()) {
            book.addOrder(bid);
            book.addOrder(ask);
            assertEquals(PRICE, book.getBestAsk());
            book.removeOrder(bid);
            book.removeOrder(ask);
            assertTrue(book.isEmpty());
        }
        writing.set(false);

        assertDoesNotThrow(() -> reader.get(5, TimeUnit.SECONDS));
    }
}
