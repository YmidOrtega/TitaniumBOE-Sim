package com.boe.simulator.server.error;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ErrorHandlerTest {
    private ErrorHandler errorHandler;

    @BeforeEach
    void setUp() {
        errorHandler = new ErrorHandler();
    }

    @Test
    void handleError_shouldIncrementCriticalErrorCount_forCriticalError() {
        int initialErrors = errorHandler.getTotalErrors();

        errorHandler.handleError(1, "test", new Exception());

        assertEquals(initialErrors + 1, errorHandler.getTotalErrors());
    }

    @Test
    void handleError_shouldIncrementWarningAndRecoveryCount_forRecoverableError() {
        int initialWarnings = errorHandler.getTotalWarnings();
        int initialRecoveries = errorHandler.getTotalRecoveries();

        errorHandler.handleError(1, "test", new java.io.IOException());

        assertEquals(initialWarnings + 1, errorHandler.getTotalWarnings());
        assertEquals(initialRecoveries + 1, errorHandler.getTotalRecoveries());
    }

    @Test
    void handleError_shouldNotIncrementCounts_forInformationalError() {
        int initialErrors = errorHandler.getTotalErrors();
        int initialWarnings = errorHandler.getTotalWarnings();

        errorHandler.handleError(1, "test", new java.net.SocketTimeoutException());

        assertEquals(initialErrors, errorHandler.getTotalErrors());
        assertEquals(initialWarnings, errorHandler.getTotalWarnings());
    }

    @Test
    void shouldTerminateConnection_shouldReturnTrue_whenErrorCountExceedsThreshold() {
        for (int i = 0; i < 11; i++) {
            errorHandler.handleError(1, "test", new Exception());
        }

        assertTrue(errorHandler.shouldTerminateConnection(1));
    }

    @Test
    void shouldTerminateConnection_shouldReturnFalse_whenErrorCountIsBelowThreshold() {
        for (int i = 0; i < 10; i++) {
            errorHandler.handleError(1, "test", new Exception());
        }

        assertFalse(errorHandler.shouldTerminateConnection(1));
    }

    @Test
    void clearConnectionStats_shouldResetErrorCountForConnection() {
        for (int i = 0; i < 11; i++) {
            errorHandler.handleError(1, "test", new Exception());
        }
        assertTrue(errorHandler.shouldTerminateConnection(1));

        errorHandler.clearConnectionStats(1);

        assertFalse(errorHandler.shouldTerminateConnection(1));
    }
}