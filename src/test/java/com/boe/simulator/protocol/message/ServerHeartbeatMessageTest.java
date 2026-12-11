package com.boe.simulator.protocol.message;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerHeartbeatMessageTest {
    @Test
    void defaultConstructor_shouldInitializeWithDefaultValues() {
        ServerHeartbeatMessage message = new ServerHeartbeatMessage();

        assertEquals(0, message.getMatchingUnit());
        assertEquals(0, message.getSequenceNumber());
    }

    @Test
    void parameterizedConstructor_shouldSetMatchingUnitAndSequenceNumber() {
        byte matchingUnit = 1;
        int sequenceNumber = 12345;

        ServerHeartbeatMessage message = new ServerHeartbeatMessage(matchingUnit, sequenceNumber);

        assertEquals(matchingUnit, message.getMatchingUnit());
        assertEquals(sequenceNumber, message.getSequenceNumber());
    }

    @Test
    void constructorWithBytes_shouldParseMessageCorrectly() {
        byte[] messageData = {
                (byte) 0xBA, (byte) 0xBA,
                0x08, 0x00,
                0x09,
                0x01,
                0x39, 0x30, 0x00, 0x00
        };

        ServerHeartbeatMessage message = new ServerHeartbeatMessage(messageData);

        assertEquals(1, message.getMatchingUnit());
        assertEquals(12345, message.getSequenceNumber());
    }

    @Test
    void toBytes_shouldReturnCorrectByteArray_whenCalled() {
        ServerHeartbeatMessage message = new ServerHeartbeatMessage((byte) 1, 12345);
        byte[] expected = {
                (byte) 0xBA, (byte) 0xBA,
                0x08, 0x00,
                0x09,
                0x01,
                0x39, 0x30, 0x00, 0x00
        };

        byte[] actual = message.toBytes();

        assertArrayEquals(expected, actual);
    }

    @Test
    void setters_shouldSetCorrectValues() {
        ServerHeartbeatMessage message = new ServerHeartbeatMessage();
        byte matchingUnit = 2;
        int sequenceNumber = 54321;

        message.setMatchingUnit(matchingUnit);
        message.setSequenceNumber(sequenceNumber);

        assertEquals(matchingUnit, message.getMatchingUnit());
        assertEquals(sequenceNumber, message.getSequenceNumber());
    }

    @Test
    void toString_shouldReturnCorrectStringRepresentation() {
        ServerHeartbeatMessage message = new ServerHeartbeatMessage((byte) 1, 12345);
        String expected = "ServerHeartbeatMessage{matchingUnit=1, sequenceNumber=12345}";

        String actual = message.toString();

        assertEquals(expected, actual);
    }
}