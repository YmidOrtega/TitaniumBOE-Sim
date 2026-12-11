package com.boe.simulator.protocol.message;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class BoeMessageTest {
    @Test
    void constructor_shouldCreateMessage_whenDataIsValid() {
        byte[] data = {0x04, 0x00, 0x01, 0x02};

        BoeMessage message = new BoeMessage(data);

        assertNotNull(message);
        assertEquals(4, message.getLength());
        assertArrayEquals(data, message.getData());
    }

    @Test
    void constructor_shouldThrowException_whenDataIsNull() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new BoeMessage(null),
                "Expected constructor to throw for null data, but it didn't");
        assertTrue(thrown.getMessage().contains("Message data must be at least 4 bytes"));
    }

    @Test
    void constructor_shouldThrowException_whenDataIsTooShort() {
        byte[] data = {0x01, 0x02, 0x03};

        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new BoeMessage(data),
                "Expected constructor to throw for data less than 4 bytes, but it didn't");
        assertTrue(thrown.getMessage().contains("Message data must be at least 4 bytes"));
    }

    @Test
    void getData_shouldReturnDefensiveCopy() {
        byte[] originalData = {0x04, 0x00, 0x01, 0x02};
        BoeMessage message = new BoeMessage(originalData);

        byte[] first = message.getData();
        byte[] second = message.getData();
        assertArrayEquals(first, second);
        assertNotSame(first, second);
    }

    @Test
    void getLength_shouldReturnCorrectLength() {
        byte[] data = {0x04, 0x00, 0x01, 0x02};
        BoeMessage message = new BoeMessage(data);

        int length = message.getLength();

        assertEquals(4, length);
    }

    @Test
    void getPayload_shouldReturnCorrectPayloadBytes() {
        byte[] data = {
                (byte) 0xBA, (byte) 0xBA,
                0x0A, 0x00,
                0x01, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x01, 0x02
        };
        BoeMessage message = new BoeMessage(data);
        byte[] expectedPayload = {0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x02};

        byte[] actualPayload = message.getPayload();

        assertArrayEquals(expectedPayload, actualPayload);
    }

    @Test
    void getPayload_shouldReturnEmptyArray_whenMessageHasNoPayload() {
        byte[] data = {(byte) 0xBA, (byte) 0xBA, 0x02, 0x00};
        BoeMessage message = new BoeMessage(data);

        byte[] payload = message.getPayload();

        assertEquals(0, payload.length);
    }

    @Test
    void getPayload_shouldReturnDefensiveCopy() {
        byte[] data = {
                (byte) 0xBA, (byte) 0xBA,
                0x0A, 0x00,
                0x01, 0x00, 0x00, 0x00, 0x00, 0x00,
                0x01, 0x02
        };
        BoeMessage message = new BoeMessage(data);
        byte[] initialPayload = message.getPayload();

        initialPayload[0] = 0x05;

        byte[] freshPayload = message.getPayload();
        assertNotEquals(initialPayload[0], freshPayload[0]);
        assertEquals(0x01, freshPayload[0]);
    }

    @ParameterizedTest
    @MethodSource("lengthFieldTestCases")
    void getLengthField_shouldReturnCorrectValue_forLittleEndianBytes(int expectedLength, byte[] data) {
        BoeMessage message = new BoeMessage(data);

        int actualLength = message.getLengthField();

        assertEquals(expectedLength, actualLength);
    }

    private static Stream<Arguments> lengthFieldTestCases() {
        return Stream.of(
                Arguments.of(4, new byte[]{(byte) 0xBA, (byte) 0xBA, 0x04, 0x00}),
                Arguments.of(256, new byte[]{(byte) 0xBA, (byte) 0xBA, 0x00, 0x01}),
                Arguments.of(32767, new byte[]{(byte) 0xBA, (byte) 0xBA, (byte) 0xFF, (byte) 0x7F}),
                Arguments.of(-1, new byte[]{(byte) 0xBA, (byte) 0xBA, (byte) 0xFF, (byte) 0xFF})
        );
    }

    @Test
    void toString_shouldReturnCorrectStringRepresentation() {
        byte[] data = {(byte) 0xBA, (byte) 0xBA, 0x04, 0x00};
        BoeMessage message = new BoeMessage(data);
        String expectedString = "BoeMessage{length=4, lengthField=4, messageType=0x00, validMarker=true}";

        String actualString = message.toString();

        assertEquals(expectedString, actualString);
    }
}