package com.boe.simulator.protocol.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WireEnumTest {

    @ParameterizedTest
    @ValueSource(bytes = {1, 2})
    void side_rejectsBinaryValues(byte raw) {
        assertThrows(IllegalArgumentException.class, () -> Side.fromByte(raw));
    }

    @ParameterizedTest
    @ValueSource(bytes = {1, 2, 3, 4})
    void ordType_rejectsBinaryValues(byte raw) {
        assertThrows(IllegalArgumentException.class, () -> OrdType.fromByte(raw));
    }

    @ParameterizedTest
    @ValueSource(bytes = {0, 1, 2, 3, 4, 6, 7})
    void timeInForce_rejectsBinaryValues(byte raw) {
        assertThrows(IllegalArgumentException.class, () -> TimeInForce.fromByte(raw));
    }

    @ParameterizedTest
    @ValueSource(chars = {'1', '2'})
    void side_roundTripsAsciiValues(char wire) {
        assertEquals((byte) wire, Side.fromByte((byte) wire).wireValue());
    }

    @ParameterizedTest
    @ValueSource(chars = {'1', '2', '3', '4'})
    void ordType_roundTripsAsciiValues(char wire) {
        assertEquals((byte) wire, OrdType.fromByte((byte) wire).wireValue());
    }

    @ParameterizedTest
    @ValueSource(chars = {'0', '1', '2', '3', '4', '6', '7'})
    void timeInForce_roundTripsAsciiValues(char wire) {
        assertEquals((byte) wire, TimeInForce.fromByte((byte) wire).wireValue());
    }
}
