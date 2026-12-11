package com.boe.simulator.server.validation;

import com.boe.simulator.protocol.message.BoeMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MessageValidatorTest {
    @Test
    void validate_shouldReturnValid_forValidMessage() {
        BoeMessage message = new BoeMessage(new byte[]{(byte) 0xBA, (byte) 0xBA, 0x08, 0x00, 0x03, 0, 0, 0, 0, 0});

        MessageValidator.ValidationResult result = MessageValidator.validate(message);

        assertTrue(result.isValid());
    }

    @Test
    void validate_shouldReturnInvalid_forNullMessage() {
        MessageValidator.ValidationResult result = MessageValidator.validate(null);

        assertFalse(result.isValid());
        assertEquals("Message is null", result.getMessage());
    }

    @Test
    void validate_shouldReturnInvalid_forInvalidStartMarker() {
        BoeMessage message = new BoeMessage(new byte[]{0x00, 0x00, 0x04, 0x00});

        MessageValidator.ValidationResult result = MessageValidator.validate(message);

        assertFalse(result.isValid());
        assertEquals("Invalid start marker", result.getMessage());
    }

    @Test
    void validate_shouldReturnInvalid_forMessageTooLong() {
        byte[] data = new byte[70000];
        data[0] = (byte) 0xBA;
        data[1] = (byte) 0xBA;
        data[2] = (byte) 0xFF;
        data[3] = (byte) 0xFF;
        BoeMessage message = new BoeMessage(data);

        MessageValidator.ValidationResult result = MessageValidator.validate(message);

        assertFalse(result.isValid());
        assertTrue(result.getMessage().startsWith("Message too long"));
    }

    @Test
    void validate_shouldReturnInvalid_forMessageShorterThanHeader() {
        BoeMessage message = new BoeMessage(new byte[]{(byte) 0xBA, (byte) 0xBA, 0x02, 0x00});

        MessageValidator.ValidationResult result = MessageValidator.validate(message);

        assertFalse(result.isValid());
        assertTrue(result.getMessage().startsWith("Message too short"));
    }

    @Test
    void validate_shouldAcceptLengthFieldAbove32K() {
        byte[] data = new byte[2 + 0x9000];
        data[0] = (byte) 0xBA;
        data[1] = (byte) 0xBA;
        data[2] = 0x00;
        data[3] = (byte) 0x90;

        assertTrue(MessageValidator.validate(new BoeMessage(data)).isValid());
    }

    @Test
    void validate_shouldReturnInvalid_forLengthFieldMismatch() {
        BoeMessage message = new BoeMessage(new byte[]{(byte) 0xBA, (byte) 0xBA, 0x05, 0x00, 0x01, 0, 0, 0, 0, 0, 0});

        MessageValidator.ValidationResult result = MessageValidator.validate(message);

        assertFalse(result.isValid());
        assertTrue(result.getMessage().startsWith("Length field mismatch"));
    }
}