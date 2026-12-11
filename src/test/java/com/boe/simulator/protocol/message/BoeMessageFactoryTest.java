package com.boe.simulator.protocol.message;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoeMessageFactoryTest {
    @Test
    void createMessage_shouldReturnLoginRequestMessage() {
        byte[] data = new LoginRequestMessage("user", "pass", "sub1", (byte) 1).toBytes();
        BoeMessage message = new BoeMessage(data);

        Object result = BoeMessageFactory.createMessage(message);

        assertTrue(result instanceof LoginRequestMessage);
    }

    @Test
    void createMessage_shouldReturnLogoutRequestMessage() {
        byte[] data = new LogoutRequestMessage((byte) 1, 123).toBytes();
        BoeMessage message = new BoeMessage(data);

        Object result = BoeMessageFactory.createMessage(message);

        assertTrue(result instanceof LogoutRequestMessage);
    }

    @Test
    void createMessage_shouldReturnClientHeartbeatMessage() {
        byte[] data = new ClientHeartbeatMessage((byte) 1, 123).toBytes();
        BoeMessage message = new BoeMessage(data);

        Object result = BoeMessageFactory.createMessage(message);

        assertTrue(result instanceof ClientHeartbeatMessage);
    }

    @Test
    void createMessage_shouldReturnServerHeartbeatMessage() {
        byte[] data = new ServerHeartbeatMessage((byte) 1, 123).toBytes();
        BoeMessage message = new BoeMessage(data);

        Object result = BoeMessageFactory.createMessage(message);

        assertTrue(result instanceof ServerHeartbeatMessage);
    }

    @Test
    void createMessage_shouldReturnLoginResponseMessage() {
        byte[] data = new LoginResponseMessage((byte) 'A', "text", 1, java.util.Map.of(1, 1)).toBytes();
        BoeMessage message = new BoeMessage(data);

        Object result = BoeMessageFactory.createMessage(message);

        assertTrue(result instanceof LoginResponseMessage);
    }

    @Test
    void createMessage_shouldReturnLogoutResponseMessage() {
        byte[] data = new LogoutResponseMessage((byte) 'U', "text", 1, java.util.Map.of(1, 1)).toBytes();
        BoeMessage message = new BoeMessage(data);

        Object result = BoeMessageFactory.createMessage(message);

        assertTrue(result instanceof LogoutResponseMessage);
    }

    @Test
    void createMessage_shouldReturnNull_forUnknownMessageType() {
        BoeMessage message = new BoeMessage(new byte[]{(byte) 0xBA, (byte) 0xBA, 0x04, 0x00, (byte) 0xFF});

        Object result = BoeMessageFactory.createMessage(message);

        assertNull(result);
    }

    @Test
    void getMessageTypeName_shouldReturnCorrectName() {
        assertEquals("LoginRequest", BoeMessageFactory.getMessageTypeName(BoeMessageFactory.LOGIN_REQUEST));
        assertEquals("LogoutRequest", BoeMessageFactory.getMessageTypeName(BoeMessageFactory.LOGOUT_REQUEST));
        assertEquals("ClientHeartbeat", BoeMessageFactory.getMessageTypeName(BoeMessageFactory.CLIENT_HEARTBEAT));
        assertEquals("ServerHeartbeat", BoeMessageFactory.getMessageTypeName(BoeMessageFactory.SERVER_HEARTBEAT));
        assertEquals("LoginResponse", BoeMessageFactory.getMessageTypeName(BoeMessageFactory.LOGIN_RESPONSE));
        assertEquals("LogoutResponse", BoeMessageFactory.getMessageTypeName(BoeMessageFactory.LOGOUT_RESPONSE));
        assertTrue(BoeMessageFactory.getMessageTypeName((byte) 0xFF).startsWith("Unknown"));
    }
}