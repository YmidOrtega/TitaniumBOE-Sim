package com.boe.simulator.server.matching;

import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class MatchingEngineTest {
    @Mock
    private OrderRepository orderRepository;

    @Mock
    private TradeRepository tradeRepository;

    private MatchingEngine matchingEngine;

    @BeforeEach
    void setUp() {
        matchingEngine = new MatchingEngine(orderRepository, tradeRepository);
    }

    private Order createOrder(String clOrdID, Side side, double price, int quantity, String symbol) {
        Order order = Order.builder()
                .clOrdID(clOrdID)
                .side(side)
                .price(new BigDecimal(price))
                .orderQty(quantity)
                .symbol(symbol)
                .ordType(OrdType.LIMIT)
                .username("testUser")
                .orderID(1L)
                .build();
        order.acknowledge();
        return order;
    }

    @Test
    void processOrder_whenNoMatch_addsOrderToBook() {
        Order buyOrder = createOrder("B1", Side.BUY, 100.0, 10, "AAPL");

        List<Trade> trades = matchingEngine.processOrder(buyOrder);

        assertTrue(trades.isEmpty(), "No trades should occur when the book is empty");

        OrderBook book = matchingEngine.getOrderBook("AAPL").orElseThrow();
        assertEquals(1, book.size(), "Order book should contain one order");
        assertEquals(buyOrder, book.getTopBidOrders().get(0), "The order in the book should be the one we added");

        verifyNoInteractions(orderRepository);
    }
}
