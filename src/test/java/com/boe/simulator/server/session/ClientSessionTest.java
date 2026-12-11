package com.boe.simulator.server.session;

import com.boe.simulator.protocol.message.SessionState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientSessionTest {
    private ClientSession session;

    @BeforeEach
    void setUp() {
        session = new ClientSession(1, "localhost");
    }

    @Test
    void incrementMessagesReceived_shouldIncrementCount() {
        int initialCount = session.getMessagesReceived();

        session.incrementMessagesReceived();

        assertEquals(initialCount + 1, session.getMessagesReceived());
    }

    @Test
    void incrementMessagesSent_shouldIncrementCount() {
        int initialCount = session.getMessagesSent();

        session.incrementMessagesSent();

        assertEquals(initialCount + 1, session.getMessagesSent());
    }

    @Test
    void updateHeartbeatSent_shouldUpdateTimestamp() {
        session.updateHeartbeatSent();

        assertNotNull(session.getLastHeartbeatSent());
    }

    @Test
    void updateHeartbeatReceived_shouldUpdateTimestamp() {
        session.updateHeartbeatReceived();

        assertNotNull(session.getLastHeartbeatReceived());
    }

    @Test
    void isAuthenticated_shouldReturnTrue_forAuthenticatedAndActiveStates() {
        session.setState(SessionState.AUTHENTICATED);
        assertTrue(session.isAuthenticated());

        session.setState(SessionState.ACTIVE);

        assertTrue(session.isAuthenticated());
    }

    @Test
    void isAuthenticated_shouldReturnFalse_forOtherStates() {
        session.setState(SessionState.CONNECTING);

        assertFalse(session.isAuthenticated());
    }

    @Test
    void terminate_shouldSetStateToDisconnected() {
        session.terminate();

        assertEquals(SessionState.DISCONNECTED, session.getState());
    }
}