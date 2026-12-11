package com.boe.simulator.server.order;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.persistence.RocksDBManager;

class OrderRepositoryWriteBehindTest {

    private static Order order(String clOrdID, long orderID) {
        return Order.builder().clOrdID(clOrdID).orderID(orderID).username("u1").sessionSubID("TCP-1")
                .side(Side.BUY).orderQty(1).price(new BigDecimal("1.00")).ordType(OrdType.LIMIT).symbol("DIS").build();
    }

    @Test
    void aFullWriteQueue_writesTheOrderSynchronouslyInsteadOfDroppingIt() throws Exception {
        RocksDBManager db = mock(RocksDBManager.class);
        OrderRepository repository = new OrderRepository(db, 1);
        repository.stopAsyncPersistence();

        repository.saveAsync(order("Q1", 1));
        verify(db, never()).put(eq(RocksDBManager.CF_ORDERS), any(), any());

        repository.saveAsync(order("Q2", 2));
        verify(db, times(1)).put(eq(RocksDBManager.CF_ORDERS), any(), any());
    }
}
