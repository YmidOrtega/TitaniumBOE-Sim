package com.boe.simulator.server.config;

import java.util.logging.Level;

public class ServerConfiguration {
    private final String host;
    private final int port;
    private final int v3UnitizedPort;
    private final int v3ConveniencePort;
    private final int v3SecondaryPort;
    private final long deepReplayIdleSeconds;
    private final int maxConnections;
    private final int connectionTimeout;
    
    private final long heartbeatIntervalSeconds;
    private final long heartbeatTimeoutSeconds;

    private final int rateLimitPerSecond;

    private final int maxUnacknowledgedMessages;
    private final int resumeReadingBelow;
    private final int maxOutboundMessages;
    private final int writeTimeoutMillis;
    private final int maxOpenOrdersPerSession;
    private final PortAttributes portAttributes;
    private final String tradeDeskUser;

    private final Level logLevel;

    private boolean marketSimulatorEnabled = true;
    
    private ServerConfiguration(Builder builder) {
        this.host = builder.host;
        this.port = builder.port;
        this.v3UnitizedPort = builder.v3UnitizedPort;
        this.v3ConveniencePort = builder.v3ConveniencePort;
        this.v3SecondaryPort = builder.v3SecondaryPort;
        this.deepReplayIdleSeconds = builder.deepReplayIdleSeconds;
        this.maxConnections = builder.maxConnections;
        this.connectionTimeout = builder.connectionTimeout;
        this.heartbeatIntervalSeconds = builder.heartbeatIntervalSeconds;
        this.heartbeatTimeoutSeconds = builder.heartbeatTimeoutSeconds;
        this.rateLimitPerSecond = builder.rateLimitPerSecond;
        this.maxUnacknowledgedMessages = builder.maxUnacknowledgedMessages;
        this.resumeReadingBelow = builder.resumeReadingBelow;
        this.maxOutboundMessages = builder.maxOutboundMessages;
        this.writeTimeoutMillis = builder.writeTimeoutMillis;
        this.maxOpenOrdersPerSession = builder.maxOpenOrdersPerSession;
        this.portAttributes = builder.portAttributes;
        this.tradeDeskUser = builder.tradeDeskUser;
        this.logLevel = builder.logLevel;
    }
    
    public static Builder builder() {
        return new Builder();
    }
    
    public static ServerConfiguration getDefault() {
        return builder().build();
    }

    public boolean isMarketSimulatorEnabled() {
        return marketSimulatorEnabled;
    }

    public void setMarketSimulatorEnabled(boolean enabled) {
        this.marketSimulatorEnabled = enabled;
    }
    
    public String getHost() { return host; }
    public int getPort() { return port; }
    /** 0 when the BOEv3 unitized port is off. */
    public int getV3UnitizedPort() { return v3UnitizedPort; }
    /** 0 when the BOEv3 convenience port is off. */
    public int getV3ConveniencePort() { return v3ConveniencePort; }

    public int getV3SecondaryPort() { return v3SecondaryPort; }

    public long getDeepReplayIdleSeconds() { return deepReplayIdleSeconds; }
    public int getMaxConnections() { return maxConnections; }
    /** Milliseconds a connection has to log in, however it paces its bytes. */
    public int getConnectionTimeout() { return connectionTimeout; }
    public long getHeartbeatIntervalSeconds() { return heartbeatIntervalSeconds; }
    public long getHeartbeatTimeoutSeconds() { return heartbeatTimeoutSeconds; }
    public int getRateLimitPerSecond() { return rateLimitPerSecond; }
    public int getMaxUnacknowledgedMessages() { return maxUnacknowledgedMessages; }
    public int getResumeReadingBelow() { return resumeReadingBelow; }
    public int getMaxOutboundMessages() { return maxOutboundMessages; }
    public int getWriteTimeoutMillis() { return writeTimeoutMillis; }
    public int getMaxOpenOrdersPerSession() { return maxOpenOrdersPerSession; }
    public PortAttributes getPortAttributes() { return portAttributes; }
    /** null when nobody may bust or correct trades. */
    public String getTradeDeskUser() { return tradeDeskUser; }
    public Level getLogLevel() { return logLevel; }
    
    @Override
    public String toString() {
        return "ServerConfiguration{" +
                "host='" + host + '\'' +
                ", port=" + port +
                ", v3UnitizedPort=" + v3UnitizedPort +
                ", v3ConveniencePort=" + v3ConveniencePort +
                ", v3SecondaryPort=" + v3SecondaryPort +
                ", maxConnections=" + maxConnections +
                ", connectionTimeout=" + connectionTimeout + "ms" +
                ", heartbeatInterval=" + heartbeatIntervalSeconds + "s" +
                ", heartbeatTimeout=" + heartbeatTimeoutSeconds + "s" +
                ", rateLimit=" + rateLimitPerSecond + "/s" +
                ", maxUnacknowledged=" + maxUnacknowledgedMessages +
                ", resumeReadingBelow=" + resumeReadingBelow +
                ", maxOutbound=" + maxOutboundMessages +
                ", writeTimeout=" + writeTimeoutMillis + "ms" +
                ", maxOpenOrdersPerSession=" + maxOpenOrdersPerSession +
                ", logLevel=" + logLevel +
                '}';
    }
    
    public static class Builder {
        private String host = "0.0.0.0";
        private int port = 8080;
        private int v3UnitizedPort;
        private int v3ConveniencePort;
        private int v3SecondaryPort;
        private long deepReplayIdleSeconds = 30;
        private int maxConnections = 100;
        private int connectionTimeout = 30000; // from the connection to a complete login
        private long heartbeatIntervalSeconds = 1;
        private long heartbeatTimeoutSeconds = 5;
        private int rateLimitPerSecond = 0; // 0 = off; the spec limit is the Port Order Rate Threshold
        private int maxUnacknowledgedMessages = 1_024;
        private int resumeReadingBelow = 960;
        private int maxOutboundMessages = 8_192;
        private int writeTimeoutMillis = 5_000; // as long as the spec lets a member stay silent
        private int maxOpenOrdersPerSession = 2_000; // spec: 200,000 per port
        private PortAttributes portAttributes = PortAttributes.SPEC_DEFAULTS;
        private String tradeDeskUser;

        public Builder portAttributes(PortAttributes portAttributes) {
            this.portAttributes = portAttributes;
            return this;
        }
        private Level logLevel = Level.INFO;
        
        public Builder host(String host) {
            this.host = host;
            return this;
        }
        
        public Builder port(int port) {
            if (port < 1 || port > 65535) throw new IllegalArgumentException("Port must be between 1 and 65535");
            this.port = port;
            return this;
        }
        
        public Builder boeV3Ports(int unitized, int convenience, int secondary) {
            int[] ports = {unitized, convenience, secondary};
            for (int i = 0; i < ports.length; i++) {
                if (ports[i] < 0 || ports[i] > 65535) throw new IllegalArgumentException("BOEv3 port must be 0 (off) or between 1 and 65535");
                for (int j = 0; j < i; j++)
                    if (ports[i] != 0 && ports[i] == ports[j]) throw new IllegalArgumentException("BOEv3 ports must differ");
            }
            this.v3UnitizedPort = unitized;
            this.v3ConveniencePort = convenience;
            this.v3SecondaryPort = secondary;
            return this;
        }

        public Builder deepReplayIdleSeconds(long seconds) {
            if (seconds < 1) throw new IllegalArgumentException("Deep replay idle period must be at least 1 second");
            this.deepReplayIdleSeconds = seconds;
            return this;
        }

        public Builder maxConnections(int maxConnections) {
            if (maxConnections < 1) throw new IllegalArgumentException("Max connections must be at least 1");
            this.maxConnections = maxConnections;
            return this;
        }
        
        public Builder connectionTimeout(int connectionTimeout) {
            if (connectionTimeout < 1000) throw new IllegalArgumentException("Connection timeout must be at least 1000ms");
            this.connectionTimeout = connectionTimeout;
            return this;
        }
        
        public Builder heartbeatIntervalSeconds(long seconds) {
            if (seconds < 1) throw new IllegalArgumentException("Heartbeat interval must be at least 1 second");
            this.heartbeatIntervalSeconds = seconds;
            return this;
        }
        
        public Builder heartbeatTimeoutSeconds(long seconds) {
            if (seconds < 5) throw new IllegalArgumentException("Heartbeat timeout must be at least 5 seconds");
            this.heartbeatTimeoutSeconds = seconds;
            return this;
        }

        public Builder rateLimitPerSecond(int limit) {
            if (limit < 0) throw new IllegalArgumentException("Rate limit must not be negative");
            this.rateLimitPerSecond = limit;
            return this;
        }

        public Builder flowControl(int maxUnacknowledged, int resumeBelow) {
            if (resumeBelow < 1 || resumeBelow > maxUnacknowledged)
                throw new IllegalArgumentException("Resume threshold must be between 1 and the pause threshold");
            this.maxUnacknowledgedMessages = maxUnacknowledged;
            this.resumeReadingBelow = resumeBelow;
            return this;
        }

        /** A member that lets the queue fill up, or one write wait this long, is disconnected. */
        public Builder outboundQueue(int maxMessages, int writeTimeoutMillis) {
            if (maxMessages < 1) throw new IllegalArgumentException("The outbound queue must hold at least 1 message");
            if (writeTimeoutMillis < 1) throw new IllegalArgumentException("Write timeout must be at least 1 ms");
            this.maxOutboundMessages = maxMessages;
            this.writeTimeoutMillis = writeTimeoutMillis;
            return this;
        }

        public Builder maxOpenOrdersPerSession(int limit) {
            if (limit < 1) throw new IllegalArgumentException("Max open orders must be at least 1");
            this.maxOpenOrdersPerSession = limit;
            return this;
        }
        
        public Builder tradeDeskUser(String username) {
            this.tradeDeskUser = username == null || username.isBlank() ? null : username.strip();
            return this;
        }

        public Builder logLevel(Level logLevel) {
            this.logLevel = logLevel;
            return this;
        }
        
        public ServerConfiguration build() {
            return new ServerConfiguration(this);
        }
    }
}