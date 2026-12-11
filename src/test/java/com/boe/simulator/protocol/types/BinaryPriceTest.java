package com.boe.simulator.protocol.types;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;

class BinaryPriceTest {
    @Test
    void fromPrice_shouldConvertBigDecimalToBinaryPrice() {
        BigDecimal price = new BigDecimal("123.4567");

        BinaryPrice binaryPrice = BinaryPrice.fromPrice(price);

        assertEquals(price.setScale(4, RoundingMode.HALF_UP), binaryPrice.toPrice());
    }

    @Test
    void fromPrice_shouldRoundBigDecimalToFourDecimalPlaces() {
        BigDecimal price = new BigDecimal("123.45678");
        BigDecimal expectedPrice = new BigDecimal("123.4568");

        BinaryPrice binaryPrice = BinaryPrice.fromPrice(price);

        assertEquals(expectedPrice.setScale(4, RoundingMode.HALF_UP), binaryPrice.toPrice());
    }

    @Test
    void fromPrice_shouldThrowException_whenPriceIsNull() {
        Throwable thrown = assertThrows(IllegalArgumentException.class, () -> BinaryPrice.fromPrice(null));
        assertEquals(IllegalArgumentException.class, thrown.getClass());
    }

    @Test
    void fromPrice_shouldHandleZeroCorrectly() {
        BigDecimal price = BigDecimal.ZERO;

        BinaryPrice binaryPrice = BinaryPrice.fromPrice(price);

        assertEquals(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), binaryPrice.toPrice());
    }

    @Test
    void fromPrice_shouldHandleNegativePriceCorrectly() {
        BigDecimal price = new BigDecimal("-10.5000");

        BinaryPrice binaryPrice = BinaryPrice.fromPrice(price);

        assertEquals(price.setScale(4, RoundingMode.HALF_UP), binaryPrice.toPrice());
    }

    @Test
    void fromRaw_shouldCreateBinaryPriceFromRawValue() {
        long rawValue = 987654321L;
        BigDecimal expectedPrice = new BigDecimal("98765.4321");

        BinaryPrice binaryPrice = BinaryPrice.fromRaw(rawValue);

        assertEquals(expectedPrice.setScale(4, RoundingMode.HALF_UP), binaryPrice.toPrice());
    }

    @Test
    void toPrice_shouldConvertRawValueToBigDecimal() {
        BinaryPrice binaryPrice = BinaryPrice.fromRaw(1234567L);
        BigDecimal expectedPrice = new BigDecimal("123.4567");

        BigDecimal actualPrice = binaryPrice.toPrice();

        assertEquals(expectedPrice.setScale(4, RoundingMode.HALF_UP), actualPrice);
    }

    @Test
    void toPrice_shouldHandleZeroRawValueCorrectly() {
        BinaryPrice binaryPrice = BinaryPrice.fromRaw(0L);

        BigDecimal price = binaryPrice.toPrice();

        assertEquals(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP), price);
    }

    @Test
    void toPrice_shouldHandleNegativeRawValueCorrectly() {
        BinaryPrice binaryPrice = BinaryPrice.fromRaw(-105000L);
        BigDecimal expectedPrice = new BigDecimal("-10.5000");

        BigDecimal actualPrice = binaryPrice.toPrice();

        assertEquals(expectedPrice.setScale(4, RoundingMode.HALF_UP), actualPrice);
    }

    @Test
    void toBytes_shouldReturnCorrectLittleEndianByteArray() {
        long rawValue = 1234567L;
        BinaryPrice binaryPrice = BinaryPrice.fromRaw(rawValue);
        ByteBuffer buffer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putLong(rawValue);
        byte[] expectedBytes = buffer.array();

        byte[] actualBytes = binaryPrice.toBytes();

        assertArrayEquals(expectedBytes, actualBytes);
    }

    @Test
    void fromBytes_shouldReconstructBinaryPriceFromByteArray() {
        long rawValue = 7654321L;
        ByteBuffer buffer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putLong(rawValue);
        byte[] bytes = buffer.array();
        BigDecimal expectedPrice = new BigDecimal("765.4321");

        BinaryPrice binaryPrice = BinaryPrice.fromBytes(bytes, 0);

        assertEquals(expectedPrice.setScale(4, RoundingMode.HALF_UP), binaryPrice.toPrice());
    }

    @Test
    void fromBytes_shouldHandleOffsetCorrectly() {
        long rawValue = 1122334455668L;
        ByteBuffer buffer = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putLong(0L); // some other data
        buffer.putLong(rawValue);
        byte[] bytes = buffer.array();
        BigDecimal expectedPrice = new BigDecimal("112233445.5668"); // Rounded

        BinaryPrice binaryPrice = BinaryPrice.fromBytes(bytes, 8);

        assertEquals(expectedPrice.setScale(4, RoundingMode.HALF_UP), binaryPrice.toPrice());
    }

    @Test
    void fromBytes_shouldThrowException_whenArrayIsTooShort() {
        byte[] shortBytes = new byte[7];

        Throwable thrown = assertThrows(IllegalArgumentException.class, () -> BinaryPrice.fromBytes(shortBytes, 0));
        assertEquals(IllegalArgumentException.class, thrown.getClass());
    }

    @Test
    void fromBytes_shouldThrowException_whenArrayIsNull() {
        Throwable thrown = assertThrows(IllegalArgumentException.class, () -> BinaryPrice.fromBytes(null, 0));
        assertEquals(IllegalArgumentException.class, thrown.getClass());
    }

    @Test
    void roundTripConversion_fromPriceToBytesAndBack_shouldPreserveValue() {
        BigDecimal originalPrice = new BigDecimal("987.654321");
        BigDecimal expectedPrice = new BigDecimal("987.6543");

        BinaryPrice binaryPrice = BinaryPrice.fromPrice(originalPrice);
        byte[] bytes = binaryPrice.toBytes();
        BinaryPrice reconstructedBinaryPrice = BinaryPrice.fromBytes(bytes, 0);
        BigDecimal finalPrice = reconstructedBinaryPrice.toPrice();

        assertEquals(expectedPrice.setScale(4, RoundingMode.HALF_UP), finalPrice);
    }
}