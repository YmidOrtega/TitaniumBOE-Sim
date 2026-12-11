package com.boe.simulator.server.metrics;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HealthMetricsTest {
    private HealthMetrics healthMetrics;

    @BeforeEach
    void setUp() {
        healthMetrics = new HealthMetrics();
    }

    @Test
    void recordBytesReceived_shouldIncrementTotalBytesReceived() {
        long initialBytes = healthMetrics.getTotalBytesReceived();

        healthMetrics.recordBytesReceived(100);

        assertEquals(initialBytes + 100, healthMetrics.getTotalBytesReceived());
    }

    @Test
    void recordBytesSent_shouldIncrementTotalBytesSent() {
        long initialBytes = healthMetrics.getTotalBytesSent();

        healthMetrics.recordBytesSent(200);

        assertEquals(initialBytes + 200, healthMetrics.getTotalBytesSent());
    }

    @Test
    void updatePeakConnections_shouldUpdatePeak_whenCurrentIsHigher() {
        healthMetrics.updatePeakConnections(5);

        healthMetrics.updatePeakConnections(10);

        assertEquals(10, healthMetrics.getPeakActiveConnections());
    }

    @Test
    void updatePeakConnections_shouldNotUpdatePeak_whenCurrentIsLower() {
        healthMetrics.updatePeakConnections(10);

        healthMetrics.updatePeakConnections(5);

        assertEquals(10, healthMetrics.getPeakActiveConnections());
    }

    @Test
    void getHealthSummary_shouldReturnCorrectSummary() {
        healthMetrics.recordBytesReceived(1024);
        healthMetrics.recordBytesSent(2048);
        healthMetrics.updatePeakConnections(15);

        String summary = healthMetrics.getHealthSummary();

        assertTrue(summary.contains("BytesRx=1024"));
        assertTrue(summary.contains("BytesTx=2048"));
        assertTrue(summary.contains("PeakConnections=15"));
    }
}