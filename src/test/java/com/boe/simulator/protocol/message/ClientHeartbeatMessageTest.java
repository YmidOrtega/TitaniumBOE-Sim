package com.boe.simulator.protocol.message;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientHeartbeatMessageTest {
    @Test
    void defaultConstructor_shouldInitializeWithDefaultValues() {
        ClientHeartbeatMessage message = new ClientHeartbeatMessage();

        assertEquals(0, message.getMatchingUnit());
        assertEquals(0, message.getSequenceNumber());
    }

    @Test
    void parameterizedConstructor_shouldSetMatchingUnitAndSequenceNumber() {
        byte matchingUnit = 1;
        int sequenceNumber = 12345;

        ClientHeartbeatMessage message = new ClientHeartbeatMessage(matchingUnit, sequenceNumber);

        assertEquals(matchingUnit, message.getMatchingUnit());
        assertEquals(sequenceNumber, message.getSequenceNumber());
    }

    @Test
    void toBytes_shouldReturnCorrectByteArray_whenCalled() {
        ClientHeartbeatMessage message = new ClientHeartbeatMessage((byte) 1, 12345);
        byte[] expected = {
                (byte) 0xBA, (byte) 0xBA,  // Start of Message
                0x08, 0x00,                 // Message Length (8 bytes)
                0x03,                       // Message Type (ClientHeartbeat)
                0x01,                       // Matching Unit
                0x39, 0x30, 0x00, 0x00      // Sequence Number (12345 in little-endian)
        };

        byte[] actual = message.toBytes();

        assertArrayEquals(expected, actual);
    }

    @Test
    void setters_shouldSetCorrectValues() {
        ClientHeartbeatMessage message = new ClientHeartbeatMessage();
        byte matchingUnit = 2;
        int sequenceNumber = 54321;

        message.setMatchingUnit(matchingUnit);
        message.setSequenceNumber(sequenceNumber);

        assertEquals(matchingUnit, message.getMatchingUnit());
        assertEquals(sequenceNumber, message.getSequenceNumber());
    }

    @Test
    void toString_shouldReturnCorrectStringRepresentation() {
        ClientHeartbeatMessage message = new ClientHeartbeatMessage((byte) 1, 12345);
        String expected = "ClientHeartbeatMessage{matchingUnit=1, sequenceNumber=12345}";

        String actual = message.toString();

        assertEquals(expected, actual);
    }
}