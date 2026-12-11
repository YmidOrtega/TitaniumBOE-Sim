package com.boe.simulator.protocol.serialization;

import com.boe.simulator.protocol.message.BoeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class BoeMessageSerializerTest {
    private BoeMessageSerializer serializer;

    @Mock
    private InputStream mockInputStream;
    
    private AutoCloseable closeable;

    @BeforeEach
    void setUp() {
        closeable = MockitoAnnotations.openMocks(this);
        serializer = new BoeMessageSerializer();
    }
    
    @AfterEach
    void tearDown() throws Exception {
        closeable.close();
    }

    @Test
    void serialize_payload_shouldPrependHeaderAndReturnCorrectBytes() {
        byte[] payload = "Hello World".getBytes();
        int expectedMessageLength = 2 + payload.length;
        int expectedTotalLength = 2 + expectedMessageLength;

        byte[] serializedMessage = serializer.serialize(payload);

        assertEquals(expectedTotalLength, serializedMessage.length);
        assertEquals((byte) 0xBA, serializedMessage[0]);
        assertEquals((byte) 0xBA, serializedMessage[1]);

        ByteBuffer buffer = ByteBuffer.wrap(serializedMessage, 2, 2).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(expectedMessageLength, buffer.getShort() & 0xFFFF);

        byte[] actualPayload = new byte[payload.length];
        System.arraycopy(serializedMessage, 4, actualPayload, 0, payload.length);
        assertArrayEquals(payload, actualPayload);
    }

    @Test
    void serialize_payload_shouldThrowException_whenPayloadIsNull() {
        assertThrows(IllegalArgumentException.class, () -> serializer.serialize((byte[]) null));
    }

    @Test
    void serialize_payload_shouldThrowException_whenPayloadIsEmpty() {
        byte[] payload = new byte[0];

        assertThrows(IllegalArgumentException.class, () -> serializer.serialize(payload));
    }

    @Test
    void serialize_payload_shouldThrowException_whenMessageIsTooLarge() {
        byte[] largePayload = new byte[65534];

        assertThrows(IllegalArgumentException.class, () -> serializer.serialize(largePayload));
    }

    @Test
    void serialize_boeMessage_shouldReturnDataFromMessage() {
        BoeMessage mockMessage = mock(BoeMessage.class);
        byte[] expectedData = {(byte) 0xBA, (byte) 0xBA, 0x05, 0x00, 0x01};
        when(mockMessage.getData()).thenReturn(expectedData);

        byte[] actualData = serializer.serialize(mockMessage);

        assertArrayEquals(expectedData, actualData);
    }

    @Test
    void deserialize_shouldReconstructMessageCorrectly_whenStreamIsValid() throws IOException {
        byte[] payload = "Test Message".getBytes();
        byte[] serialized = serializer.serialize(payload);
        InputStream inputStream = new ByteArrayInputStream(serialized);

        BoeMessage deserializedMessage = serializer.deserialize(inputStream);

        assertArrayEquals(serialized, deserializedMessage.getData());
        assertArrayEquals(payload, deserializedMessage.getPayload());
    }

    @Test
    void deserialize_shouldThrowException_whenStreamIsEmpty() {
        InputStream emptyStream = new ByteArrayInputStream(new byte[0]);

        assertThrows(IOException.class, () -> serializer.deserialize(emptyStream));
    }

    @Test
    void deserialize_shouldThrowException_whenMarkerIsInvalid() {
        byte[] invalidMessage = {0x00, 0x00, 0x05, 0x00, 0x01};
        InputStream invalidStream = new ByteArrayInputStream(invalidMessage);

        assertThrows(IOException.class, () -> serializer.deserialize(invalidStream));
    }

    @Test
    void deserialize_shouldThrowException_whenStreamEndsPrematurely() {
        byte[] partialMessage = {(byte) 0xBA, (byte) 0xBA, 0x0A, 0x00};
        InputStream partialStream = new ByteArrayInputStream(partialMessage);

        assertThrows(IOException.class, () -> serializer.deserialize(partialStream));
    }

    @Test
    void deserialize_shouldThrowException_whenMessageLengthIsInvalid() {
        byte[] invalidLengthMessage = {(byte) 0xBA, (byte) 0xBA, 0x03, 0x00};
        InputStream invalidStream = new ByteArrayInputStream(invalidLengthMessage);

        assertThrows(IOException.class, () -> serializer.deserialize(invalidStream));
    }

    @Test
    void deserialize_shouldHandleMinimumValidMessage() throws IOException {
        byte[] minMessage = {
                (byte) 0xBA, (byte) 0xBA, // Start of message
                0x08, 0x00,             // Message length (2 + 6)
                (byte) 0x01,            // Message Type
                (byte) 0x00,            // Matching Unit
                0x00, 0x00, 0x00, 0x00    // Sequence Number
        };
        InputStream inputStream = new ByteArrayInputStream(minMessage);

        BoeMessage message = serializer.deserialize(inputStream);

        assertNotNull(message);
        assertEquals(10, message.getLength());
        assertEquals(6, message.getPayload().length);
    }

    @Test
    void roundTrip_serializeAndDeserialize_shouldPreservePayload() throws IOException {
        byte[] payload = "Round trip test data with special chars: åéñ".getBytes();

        byte[] serialized = serializer.serialize(payload);
        InputStream inputStream = new ByteArrayInputStream(serialized);
        BoeMessage deserializedMessage = serializer.deserialize(inputStream);

        assertArrayEquals(payload, deserializedMessage.getPayload());
    }

    @Test
    void roundTrip_multipleMessages_shouldDeserializeCorrectly() throws IOException {
        byte[] payload1 = "First message".getBytes();
        byte[] payload2 = "Second message".getBytes();
        byte[] serialized1 = serializer.serialize(payload1);
        byte[] serialized2 = serializer.serialize(payload2);
        byte[] combined = new byte[serialized1.length + serialized2.length];
        System.arraycopy(serialized1, 0, combined, 0, serialized1.length);
        System.arraycopy(serialized2, 0, combined, serialized1.length, serialized2.length);
        InputStream inputStream = new ByteArrayInputStream(combined);

        BoeMessage message1 = serializer.deserialize(inputStream);
        BoeMessage message2 = serializer.deserialize(inputStream);

        assertArrayEquals(payload1, message1.getPayload());
        assertArrayEquals(payload2, message2.getPayload());
    }

    @Test
    void serialize_shouldHandleMaxPayloadSize() {
        int maxPayloadSize = 65533;
        byte[] largePayload = new byte[maxPayloadSize];

        byte[] serialized = serializer.serialize(largePayload);
        ByteBuffer buffer = ByteBuffer.wrap(serialized, 2, 2).order(ByteOrder.LITTLE_ENDIAN);
        int messageLength = buffer.getShort() & 0xFFFF;

        assertEquals(2 + maxPayloadSize, messageLength);
    }
}