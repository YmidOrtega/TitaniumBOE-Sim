package com.boe.simulator.server.matching;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.order.Order;

import static org.junit.jupiter.api.Assertions.*;

/** A price level keeps time priority whatever is removed or requeued, at any position. */
class OrderBookLevelTest {
    private final OrderBook book = new OrderBook("AAPL");
    private long ids;

    private Order resting(Side side, String price) {
        Order order = Order.builder().clOrdID("C" + ids).side(side).price(new BigDecimal(price)).orderQty(10)
                .symbol("AAPL").ordType(OrdType.LIMIT).username("u").orderID(++ids).build();
        order.acknowledge();
        book.addOrder(order);
        return order;
    }

    @Test
    void theBestOrderIsTheOldestAtTheBestPrice() {
        resting(Side.SELL, "50.10");
        Order first = resting(Side.SELL, "50.00");
        resting(Side.SELL, "50.00");

        assertSame(first, book.bestOrder(Side.SELL));
        assertNull(book.bestOrder(Side.BUY));
    }

    @Test
    void removingFromTheMiddleKeepsTheOthersInArrivalOrder() {
        Order a = resting(Side.BUY, "50.00");
        Order b = resting(Side.BUY, "50.00");
        Order c = resting(Side.BUY, "50.00");

        assertTrue(book.removeOrder(b));

        assertEquals(java.util.List.of(a, c), book.getTopBidOrders());
        assertFalse(book.removeOrder(b), "an order leaves the book once");
    }

    @Test
    void aRequeuedOrderLosesItsPlaceAndGoesLast() {
        Order a = resting(Side.SELL, "50.00");
        Order b = resting(Side.SELL, "50.00");

        book.requeue(a);

        assertEquals(java.util.List.of(b, a), book.getTopAskOrders());
        assertSame(b, book.bestOrder(Side.SELL));
    }

    @Test
    void anEmptiedLevelLeavesTheBook() {
        Order only = resting(Side.BUY, "50.00");
        Order lower = resting(Side.BUY, "49.00");

        book.removeOrder(only);

        assertEquals(new BigDecimal("49.00"), book.getBestBid());
        assertSame(lower, book.bestOrder(Side.BUY));
    }
}
