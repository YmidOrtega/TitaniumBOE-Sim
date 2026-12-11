package com.boe.simulator.protocol.v3;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class V3CodecTest {

    private final V3Codec exchange = V3Codec.exchangeSide();
    private final V3Codec member = V3Codec.memberSide();

    private static byte[] withLength(byte[] bytes) {
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putShort(2, (short) (bytes.length - 2));
        return bytes;
    }

    @Test
    void readsBackToBackMessagesFromAStream() throws Exception {
        byte[] heartbeat = V3Message.create(CLIENT_HEARTBEAT).toBytes();
        byte[] cancel = V3Message.create(CANCEL_ORDER).sequenceNumber(7).text(ORIG_CL_ORD_ID, "A1").toBytes();
        byte[] stream = new byte[heartbeat.length + cancel.length];
        System.arraycopy(heartbeat, 0, stream, 0, heartbeat.length);
        System.arraycopy(cancel, 0, stream, heartbeat.length, cancel.length);
        ByteArrayInputStream in = new ByteArrayInputStream(stream);

        assertEquals(CLIENT_HEARTBEAT, exchange.read(in).layout());
        V3Message read = exchange.read(in);
        assertEquals("A1", read.text(ORIG_CL_ORD_ID));
        assertEquals(7, read.sequenceNumber());
        assertThrows(EOFException.class, () -> exchange.read(in));
    }

    @Test
    void invalidHeaders_areProtocolViolations() {
        byte[] v2Marker = V3Message.create(CLIENT_HEARTBEAT).toBytes();
        v2Marker[0] = (byte) 0xBA;
        v2Marker[1] = (byte) 0xBA;
        assertTrue(assertThrows(V3ProtocolException.class, () -> exchange.read(new ByteArrayInputStream(v2Marker)))
                .getMessage().contains("not B0 E3"));

        byte[] tooShort = {(byte) 0xB0, (byte) 0xE3, 0x04, 0x00, 0x03, 0x00};
        assertThrows(V3ProtocolException.class, () -> exchange.read(new ByteArrayInputStream(tooShort)));

        byte[] unknownType = V3Message.create(CLIENT_HEARTBEAT).toBytes();
        unknownType[4] = 0x7F;
        assertTrue(assertThrows(V3ProtocolException.class, () -> exchange.decode(unknownType))
                .getMessage().contains("0x007F"));
    }

    @Test
    void messagesTravelOnlyInTheirDocumentedDirection() {
        byte[] ack = V3Message.create(ORDER_ACKNOWLEDGEMENT).toBytes();
        assertThrows(V3ProtocolException.class, () -> exchange.decode(ack));
        byte[] order = V3Message.create(NEW_ORDER).toBytes();
        assertThrows(V3ProtocolException.class, () -> member.decode(order));
    }

    @Test
    void memberMessages_mustHaveTheExactLengthOfTheirType() {
        byte[] longer = withLength(Arrays.copyOf(V3Message.create(CANCEL_ORDER).toBytes(), CANCEL_ORDER.fixedSize() + 1));
        assertThrows(V3ProtocolException.class, () -> exchange.decode(longer));

        byte[] shorter = withLength(Arrays.copyOf(V3Message.create(CANCEL_ORDER).toBytes(), CANCEL_ORDER.fixedSize() - 1));
        assertThrows(V3ProtocolException.class, () -> exchange.decode(shorter));
    }

    @Test
    void repeatingGroups_mustMatchTheirCount() throws Exception {
        byte[] purge = V3Message.create(PURGE_ORDERS, 2).toBytes();
        purge[PURGE_ORDERS.fixedSize() - 1] = 3;
        assertThrows(V3ProtocolException.class, () -> exchange.decode(purge));

        purge[PURGE_ORDERS.fixedSize() - 1] = 2;
        assertEquals(2, exchange.decode(purge).groupEntries());
    }

    @Test
    void cboeMessagesWithoutAGroup_mayCarryNewTrailingFields() throws Exception {
        byte[] ack = V3Message.create(ORDER_ACKNOWLEDGEMENT).sequenceNumber(9).toBytes();
        byte[] extended = withLength(Arrays.copyOf(ack, ack.length + 4));
        assertEquals(9, member.decode(extended).sequenceNumber());

        byte[] login = V3Message.create(LOGIN_RESPONSE, 1).toBytes();
        byte[] extendedGroup = withLength(Arrays.copyOf(login, login.length + 4));
        assertThrows(V3ProtocolException.class, () -> member.decode(extendedGroup));
    }

    @Test
    void prices_keepFourImpliedDecimals_inEightAndFourBytes() {
        V3Message quote = V3Message.create(QUOTE_UPDATE_SHORT, 1)
                .price(0, PRICE, new BigDecimal("-12.34"))
                .binary(0, ORDER_QTY, 65_535);
        assertEquals(new BigDecimal("-12.3400"), quote.price(0, PRICE));
        assertEquals(65_535, quote.binary(0, ORDER_QTY));

        V3Message order = V3Message.create(NEW_ORDER);
        assertThrows(ArithmeticException.class, () -> order.price(PRICE, new BigDecimal("1.00001")), "No silent rounding");
        order.price(PRICE, null);
        assertEquals(new BigDecimal("0.0000"), order.price(PRICE));
    }

    @Test
    void binaries_areUnsigned() {
        V3Message ack = V3Message.create(ORDER_ACKNOWLEDGEMENT).binary(LEAVES_QTY, 0xFFFF_FFFFL).sequenceNumber(-1).matchingUnit(255);
        assertEquals(4_294_967_295L, ack.binary(LEAVES_QTY));
        assertEquals(255, ack.matchingUnit());
        assertEquals("OrderAcknowledgementUSOptionsV1{unit=255, seq=4294967295}", ack.toString());
    }

    @Test
    void textFields_areNulPaddedAndBounded() {
        V3Message cancel = V3Message.create(CANCEL_ORDER).text(ORIG_CL_ORD_ID, "LONGER-THAN-NEEDED").text(ORIG_CL_ORD_ID, "A1");
        assertEquals("A1", cancel.text(ORIG_CL_ORD_ID));
        assertThrows(IllegalArgumentException.class, () -> cancel.text(CLEARING_FIRM, "TOOLONG"));
        assertEquals("CancelOrderUSOptionsV1 has no Symbol", assertThrows(IllegalArgumentException.class, () -> cancel.text(SYMBOL, "AAPL")).getMessage());
        assertThrows(IndexOutOfBoundsException.class, () -> V3Message.create(PURGE_ORDERS, 1).binary(1, CUSTOM_GROUP_ID));
        assertThrows(IllegalArgumentException.class, () -> V3Message.create(PURGE_ORDERS, 1).binary(0, ORDER_QTY));
    }

    @Test
    void invalidField_reportsTheFirstFieldOutsideItsDataType() {
        V3Message order = V3Message.create(NEW_ORDER).text(CL_ORD_ID, "A1").text(SYMBOL, "AAPL");
        assertNull(order.invalidField());

        assertEquals(CLEARING_FIRM, V3Message.create(NEW_ORDER).text(CLEARING_FIRM, "AB1").invalidField(), "Alpha has no digits");
        assertEquals(SYMBOL, V3Message.create(NEW_ORDER).text(SYMBOL, "AA-L").invalidField(), "Alphanumeric has no punctuation");
        assertEquals(CL_ORD_ID, V3Message.create(NEW_ORDER).text(CL_ORD_ID, "A\tB").invalidField(), "Text is printable");

        byte[] nulInside = V3Message.create(CANCEL_ORDER).text(ORIG_CL_ORD_ID, "AB").toBytes();
        nulInside[12] = 0;
        assertEquals(ORIG_CL_ORD_ID, V3Message.wrap(CANCEL_ORDER, nulInside).invalidField(), "NUL fills only on the right");

        byte[] modify = V3Message.create(MODIFY_ORDER).toBytes();
        modify[100] = 1;
        assertEquals(RESERVED, V3Message.wrap(MODIFY_ORDER, modify).invalidField(), "Reserved is NUL from the member");

        V3Message quote = V3Message.create(QUOTE_UPDATE, 1).text(0, QUOTE_SYMBOL, "AB-C");
        assertEquals(QUOTE_SYMBOL, quote.invalidField());
        assertEquals("AB-C", quote.text(0, QUOTE_SYMBOL));
    }

    @Test
    void layouts_rejectInconsistentDefinitions() {
        V3Layout.Builder duplicate = V3Layout.builder("X", 0xFFFF, V3Layout.Direction.MEMBER_TO_CBOE, true)
                .field(SYMBOL, 8).field(SYMBOL, 8);
        assertThrows(IllegalStateException.class, duplicate::build);

        V3Layout.Builder wrongSize = V3Layout.builder("X", 0xFFFF, V3Layout.Direction.MEMBER_TO_CBOE, true).field(PRICE, 2);
        assertThrows(IllegalStateException.class, wrongSize::build);

        V3Layout.Builder countNotAField = V3Layout.builder("X", 0xFFFF, V3Layout.Direction.MEMBER_TO_CBOE, true)
                .group(QUOTE_CNT).field(CUSTOM_GROUP_ID, 2);
        assertThrows(IllegalStateException.class, countNotAField::build);

        assertEquals("NewOrderUSOptionsV1 (0x07D1)", NEW_ORDER.toString());
        assertTrue(NEW_ORDER.isSequenced());
        assertEquals(V3Layout.HEADER_SIZE, CLIENT_HEARTBEAT.fixedSize());
        assertArrayEquals(new byte[]{(byte) 0xB0, (byte) 0xE3, 0x0A, 0x00, 0x03, 0x00, 0, 0, 0, 0, 0, 0},
                V3Message.create(CLIENT_HEARTBEAT).toBytes(), "Client Heartbeat, p.34");
    }
}
