package com.boe.simulator.protocol.message;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.OrderReason;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.session.BoeSessionState;

class BoeV2EventEncoderTest {

    private static final int TRANSACT_TIME_OFFSET = 10; // after SOM(2) + Length(2) + Type(1) + Unit(1) + Sequence(4)

    private final ReturnBitfields bitfields = ReturnBitfields.parse(1, ByteBuffer.wrap(new byte[]{
            0x08, 0x00, (byte) 0x81, 0x2C, 0x03, 0x00, 0x41, 0x40
    }).order(ByteOrder.LITTLE_ENDIAN));
    private final BoeV2EventEncoder encoder = new BoeV2EventEncoder(bitfields);

    private static Order order() {
        return Order.builder()
                .clOrdID("ORD001")
                .orderID(42L)
                .side(Side.BUY)
                .orderQty(100)
                .price(new BigDecimal("1.50"))
                .symbol("SPX")
                .build();
    }

    private static Trade trade() {
        return new Trade(9999L, "SPX", 42L, "ORD001", "user",
                43L, "ORD002", "user2",
                50, new BigDecimal("1.50"), Instant.parse("2026-12-11T15:00:00Z"), (byte) 1, "", Side.BUY);
    }

    @Test
    void executed_isTheOrderExecutedMessageOfTheSessionBitfields() {
        Order order = order();
        OrderExecutedMessage expected = OrderExecutedMessage.fromTrade(trade(), order, true, bitfields);
        expected.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        expected.setSequenceNumber(7);

        assertArrayEquals(expected.toBytes(), encoder.executed(order, trade(), true).apply(7));
    }

    @Test
    void cancelled_carriesTheSubreasonAndTheSequence() {
        Order order = order();
        OrderCancelledMessage expected = OrderCancelledMessage.fromOrder(order, OrderReason.USER_REQUESTED, OrderReturnFields.forOrder(order)
                .put(ReturnField.SUBREASON, OrderReason.SUB_FIRM_DISCONNECT)
                .select(bitfields, OrderCancelledMessage.MESSAGE_TYPE));
        expected.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        expected.setSequenceNumber(3);

        byte[] actual = encoder.cancelled(order, OrderReason.USER_REQUESTED, OrderReason.SUB_FIRM_DISCONNECT).apply(3);

        assertArrayEquals(withoutTransactTime(expected.toBytes()), withoutTransactTime(actual));
        assertEquals(BoeSessionState.MATCHING_UNIT, actual[5]);
        assertEquals(3, ByteBuffer.wrap(actual, 6, 4).order(ByteOrder.LITTLE_ENDIAN).getInt());
    }

    @Test
    void restated_isTheOrderRestatedMessageOfTheSessionBitfields() {
        Order order = order();
        OrderRestatedMessage expected = OrderRestatedMessage.fromOrder(order, (byte) 'L', bitfields);
        expected.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        expected.setSequenceNumber(5);

        byte[] actual = encoder.restated(order, (byte) 'L').apply(5);

        assertArrayEquals(withoutTransactTime(expected.toBytes()), withoutTransactTime(actual));
    }

    @Test
    void nullBitfields_meanNoReturnFields() {
        BoeV2EventEncoder bare = new BoeV2EventEncoder(null);
        assertNotNull(bare.returnBitfields());
        assertArrayEquals(BoeV2EventEncoder.NO_RETURN_FIELDS.executed(order(), trade(), false).apply(1),
                bare.executed(order(), trade(), false).apply(1));
    }

    @Test
    void restatementsAcrossDays_areOrderAcknowledgmentsWithLiquidityIndicatorAAndDOrC() {
        BoeV2EventEncoder liquidity = new BoeV2EventEncoder(ReturnBitfields.parse(1, ByteBuffer.wrap(new byte[]{
                0x0C, 0x00, (byte) 0x81, OrderAcknowledgmentMessage.MESSAGE_TYPE, 7, 0, 0, 0, 0, 0x40, 0, 0x01
        }).order(ByteOrder.LITTLE_ENDIAN)));

        OrderAcknowledgmentMessage doneForDay = OrderAcknowledgmentMessage.fromBytes(liquidity.doneForDay(order()).apply(4));
        OrderAcknowledgmentMessage carried = OrderAcknowledgmentMessage.fromBytes(liquidity.carried(order()).apply(5));

        assertEquals(4, doneForDay.getSequenceNumber());
        assertEquals("A", doneForDay.getReturnFields().get(ReturnField.BASE_LIQUIDITY_INDICATOR));
        assertEquals("D", doneForDay.getReturnFields().get(ReturnField.SUB_LIQUIDITY_INDICATOR));
        assertEquals("C", carried.getReturnFields().get(ReturnField.SUB_LIQUIDITY_INDICATOR));
    }

    private static byte[] withoutTransactTime(byte[] bytes) {
        byte[] copy = bytes.clone();
        Arrays.fill(copy, TRANSACT_TIME_OFFSET, TRANSACT_TIME_OFFSET + 8, (byte) 0);
        return copy;
    }
}
