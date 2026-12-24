package com.boe.simulator.server.config;

import org.junit.jupiter.api.Test;

import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.*;

class ServerConfigurationTest {
    @Test
    void builder_shouldBuildWithDefaultValues() {
        ServerConfiguration config = ServerConfiguration.builder().build();

        assertEquals("0.0.0.0", config.getHost());
        assertEquals(8080, config.getPort());
        assertEquals(100, config.getMaxConnections());
        assertEquals(30000, config.getConnectionTimeout());
        assertEquals(1, config.getHeartbeatIntervalSeconds());
        assertEquals(5, config.getHeartbeatTimeoutSeconds());
        assertEquals(Level.INFO, config.getLogLevel());
    }

    @Test
    void builder_shouldBuildWithCustomValues() {
        ServerConfiguration config = ServerConfiguration.builder()
                .host("localhost")
                .port(9090)
                .maxConnections(50)
                .connectionTimeout(10000)
                .heartbeatIntervalSeconds(5)
                .heartbeatTimeoutSeconds(15)
                .logLevel(Level.WARNING)
                .build();

        assertEquals("localhost", config.getHost());
        assertEquals(9090, config.getPort());
        assertEquals(50, config.getMaxConnections());
        assertEquals(10000, config.getConnectionTimeout());
        assertEquals(5, config.getHeartbeatIntervalSeconds());
        assertEquals(15, config.getHeartbeatTimeoutSeconds());
        assertEquals(Level.WARNING, config.getLogLevel());
    }

    @Test
    void builder_shouldThrowException_forInvalidPort() {
        ServerConfiguration.Builder builder = ServerConfiguration.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.port(0));
        assertThrows(IllegalArgumentException.class, () -> builder.port(65536));
    }

    @Test
    void builder_shouldThrowException_forInvalidMaxConnections() {
        ServerConfiguration.Builder builder = ServerConfiguration.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.maxConnections(0));
    }

    @Test
    void builder_shouldThrowException_forInvalidConnectionTimeout() {
        ServerConfiguration.Builder builder = ServerConfiguration.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.connectionTimeout(999));
    }

    @Test
    void builder_shouldThrowException_forInvalidHeartbeatInterval() {
        ServerConfiguration.Builder builder = ServerConfiguration.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.heartbeatIntervalSeconds(0));
    }

    @Test
    void builder_shouldThrowException_forInvalidHeartbeatTimeout() {
        ServerConfiguration.Builder builder = ServerConfiguration.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.heartbeatTimeoutSeconds(4));
    }

    @Test
    void getDefault_shouldReturnDefaultConfiguration() {
        ServerConfiguration config = ServerConfiguration.getDefault();

        assertEquals("0.0.0.0", config.getHost());
        assertEquals(8080, config.getPort());
        assertEquals(100, config.getMaxConnections());
    }

    @Test
    void boeV3Ports_areOffByDefault_andMustBeValidAndDistinct() {
        ServerConfiguration off = ServerConfiguration.builder().build();
        assertEquals(0, off.getV3UnitizedPort());
        assertEquals(0, off.getV3ConveniencePort());

        ServerConfiguration on = ServerConfiguration.builder().boeV3Ports(8082, 8083, 8084).build();
        assertEquals(8082, on.getV3UnitizedPort());
        assertEquals(8083, on.getV3ConveniencePort());
        assertEquals(8084, on.getV3SecondaryPort());
        assertTrue(on.toString().contains("v3UnitizedPort=8082"));

        ServerConfiguration.Builder builder = ServerConfiguration.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.boeV3Ports(8082, 8082, 0));
        assertThrows(IllegalArgumentException.class, () -> builder.boeV3Ports(8082, 8083, 8083));
        assertThrows(IllegalArgumentException.class, () -> builder.boeV3Ports(8084, 0, 8084));
        assertThrows(IllegalArgumentException.class, () -> builder.boeV3Ports(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> builder.boeV3Ports(0, 70_000, 0));
        assertEquals(0, builder.boeV3Ports(0, 0, 0).build().getV3UnitizedPort(), "All off is valid");
    }

    @Test
    void deepReplayIdle_defaultsTo30Seconds_andMustBePositive() {
        assertEquals(30, ServerConfiguration.builder().build().getDeepReplayIdleSeconds());
        assertThrows(IllegalArgumentException.class, () -> ServerConfiguration.builder().deepReplayIdleSeconds(0));
    }

    @Test
    void outboundQueue_hasDefaults_andMustBePositive() {
        ServerConfiguration config = ServerConfiguration.builder().build();
        assertEquals(8_192, config.getMaxOutboundMessages());
        assertEquals(5_000, config.getWriteTimeoutMillis());
        ServerConfiguration.Builder builder = ServerConfiguration.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.outboundQueue(0, 1));
        assertThrows(IllegalArgumentException.class, () -> builder.outboundQueue(1, 0));
    }

    @Test
    void defaultEfid_mustBeOneToFourLetters() {
        assertEquals("DFLT", PortAttributes.SPEC_DEFAULTS.withDefaults(null, "DFLT", null).defaultClearingFirm());
        assertNull(PortAttributes.SPEC_DEFAULTS.defaultClearingFirm(), "Spec default: None");
        for (String invalid : new String[]{"", "ABCDE", "AB1", "A B"}) {
            assertThrows(IllegalArgumentException.class, () -> PortAttributes.SPEC_DEFAULTS.withDefaults(null, invalid, null), invalid);
        }
    }
}
