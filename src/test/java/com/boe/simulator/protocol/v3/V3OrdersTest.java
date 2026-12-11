package com.boe.simulator.protocol.v3;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.BoeTime;
import com.boe.simulator.protocol.types.Capacity;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;

class V3OrdersTest {
    private final V3Orders orders = new V3Orders(() -> 3);
    private final V3Codec member = V3Codec.memberSide();

    private static Order sell() {
        return Order.builder()
                .clOrdID("S1").orderID(43L).side(Side.SELL).orderQty(100)
                .price(new BigDecimal("1.50")).symbol("SPX").clearingFirm("DFLT")
                .capacity(Capacity.CUSTOMER)
                .build();
    }

    private static Trade trade() {
        return new Trade(9999L, "SPX", 42L, "B1", "buyer", 43L, "S1", "seller",
                50, new BigDecimal("1.50"), Instant.parse("2026-12-11T15:00:00Z"), (byte) 1, "", Side.BUY);
    }

    @Test
    void tradeCorrect_carriesTheLastAndCorrectedValues() throws Exception {
        Trade corrected = trade().corrected(new BigDecimal("1.55"), 40);

        V3Message message = member.decode(orders.tradeCancelledOrCorrected(sell(), trade(), corrected, false).apply(8));

        assertEquals(V3Messages.TRADE_CANCEL_CORRECT, message.layout());
        assertEquals(8, message.sequenceNumber());
        assertEquals(3, message.binary(IN_FLIGHT));
        assertEquals("S1", message.text(CL_ORD_ID));
        assertEquals(43L, message.binary(ORDER_ID));
        assertEquals(9999L, message.binary(EXEC_REF_ID), "The ExecID of the fill");
        assertEquals('2', message.character(SIDE));
        assertEquals('A', message.character(BASE_LIQUIDITY_INDICATOR));
        assertEquals("DFLT", message.text(CLEARING_FIRM));
        assertEquals(50, message.binary(LAST_SHARES));
        assertEquals(0, new BigDecimal("1.50").compareTo(message.price(LAST_PX)));
        assertEquals(0, new BigDecimal("1.55").compareTo(message.price(CORRECTED_PRICE)));
        assertEquals(40, message.binary(CORRECTED_SIZE));
        assertEquals(BoeTime.toEpochNanos(trade().getExecutionTime()), message.binary(ORIG_TIME));
        assertEquals("SPX", message.text(SYMBOL));
        assertEquals('C', message.character(CAPACITY));
    }

    @Test
    void tradeCancel_zeroesTheCorrectedPriceAndSize() throws Exception {
        V3Message message = member.decode(orders.tradeCancelledOrCorrected(sell(), trade(), trade().busted(), true).apply(9));

        assertEquals('R', message.character(BASE_LIQUIDITY_INDICATOR));
        assertEquals(50, message.binary(LAST_SHARES));
        assertEquals(0, BigDecimal.ZERO.compareTo(message.price(CORRECTED_PRICE)));
        assertEquals(0, message.binary(CORRECTED_SIZE));
    }
}
