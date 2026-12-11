package com.boe.simulator.protocol.message;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class LogoutRequestMessageTest {
    @Test
    void defaultConstructor_shouldInitializeWithDefaultValues() {
        LogoutRequestMessage message = new LogoutRequestMessage();

        assertEquals(0, message.getMatchingUnit());
        assertEquals(0, message.getSequenceNumber());
    }

    @Test
    void parameterizedConstructor_shouldSetMatchingUnitAndSequenceNumber() {
        byte matchingUnit = 1;
        int sequenceNumber = 12345;

        LogoutRequestMessage message = new LogoutRequestMessage(matchingUnit, sequenceNumber);

        assertEquals(matchingUnit, message.getMatchingUnit());
        assertEquals(sequenceNumber, message.getSequenceNumber());
    }

    @Test
    void toBytes_shouldReturnCorrectByteArray_whenCalled() {
        LogoutRequestMessage message = new LogoutRequestMessage((byte) 1, 12345);
        byte[] expected = {
                (byte) 0xBA, (byte) 0xBA,
                0x08, 0x00,
                0x02,
                0x01,
                0x39, 0x30, 0x00, 0x00
        };

        byte[] actual = message.toBytes();

        assertArrayEquals(expected, actual);
    }

    @Test
    void setters_shouldSetCorrectValues() {
        LogoutRequestMessage message = new LogoutRequestMessage();
        byte matchingUnit = 2;
        int sequenceNumber = 54321;

        message.setMatchingUnit(matchingUnit);
        message.setSequenceNumber(sequenceNumber);

        assertEquals(matchingUnit, message.getMatchingUnit());
        assertEquals(sequenceNumber, message.getSequenceNumber());
    }

    @Test
    void toString_shouldReturnCorrectStringRepresentation() {
        LogoutRequestMessage message = new LogoutRequestMessage((byte) 1, 12345);
        String expected = "LogoutRequestMessage{matchingUnit=1, sequenceNumber=12345}";

        String actual = message.toString();

        assertEquals(expected, actual);
    }
}