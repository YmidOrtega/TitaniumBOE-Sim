package com.boe.simulator.server.session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SessionStatisticsTest {
    private SessionStatistics sessionStatistics;

    @BeforeEach
    void setUp() {
        sessionStatistics = new SessionStatistics();
    }

    @Test
    void incrementTotalConnections_shouldIncrementCount() {
        int initialCount = sessionStatistics.getTotalConnections();

        sessionStatistics.incrementTotalConnections();

        assertEquals(initialCount + 1, sessionStatistics.getTotalConnections());
    }

    @Test
    void incrementSuccessfulLogins_shouldIncrementCount() {
        int initialCount = sessionStatistics.getSuccessfulLogins();

        sessionStatistics.incrementSuccessfulLogins();

        assertEquals(initialCount + 1, sessionStatistics.getSuccessfulLogins());
    }

    @Test
    void incrementFailedLogins_shouldIncrementCount() {
        int initialCount = sessionStatistics.getFailedLogins();

        sessionStatistics.incrementFailedLogins();

        assertEquals(initialCount + 1, sessionStatistics.getFailedLogins());
    }

    @Test
    void incrementMessagesReceived_shouldIncrementCount() {
        long initialCount = sessionStatistics.getTotalMessagesReceived();

        sessionStatistics.incrementMessagesReceived();

        assertEquals(initialCount + 1, sessionStatistics.getTotalMessagesReceived());
    }

    @Test
    void incrementMessagesSent_shouldIncrementCount() {
        long initialCount = sessionStatistics.getTotalMessagesSent();

        sessionStatistics.incrementMessagesSent();

        assertEquals(initialCount + 1, sessionStatistics.getTotalMessagesSent());
    }

    @Test
    void incrementHeartbeatsReceived_shouldIncrementCount() {
        long initialCount = sessionStatistics.getTotalHeartbeatsReceived();

        sessionStatistics.incrementHeartbeatsReceived();

        assertEquals(initialCount + 1, sessionStatistics.getTotalHeartbeatsReceived());
    }

    @Test
    void incrementHeartbeatsSent_shouldIncrementCount() {
        long initialCount = sessionStatistics.getTotalHeartbeatsSent();

        sessionStatistics.incrementHeartbeatsSent();

        assertEquals(initialCount + 1, sessionStatistics.getTotalHeartbeatsSent());
    }

    @Test
    void toString_shouldReturnCorrectStringRepresentation() {
        String s = sessionStatistics.toString();

        assertTrue(s.contains("totalConnections=0"));
        assertTrue(s.contains("successfulLogins=0"));
        assertTrue(s.contains("failedLogins=0"));
        assertTrue(s.contains("messagesRx=0"));
        assertTrue(s.contains("messagesTx=0"));
        assertTrue(s.contains("heartbeatsRx=0"));
        assertTrue(s.contains("heartbeatsTx=0"));
    }
}