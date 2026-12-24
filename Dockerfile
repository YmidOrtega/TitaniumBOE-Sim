# Multi-stage build for optimal image size
FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /app

# Copy pom.xml first for dependency caching
COPY pom.xml ./

# Download dependencies (cached layer)
RUN mvn dependency:go-offline -B

# Copy source
# Increment CACHE_BUST to force Railway to rebuild from this layer onward
ARG CACHE_BUST=1
COPY src ./src

# Build the fat JAR
RUN mvn clean package -DskipTests -B

# Runtime stage — Debian-based for full glibc compatibility (RocksDB JNI)
FROM eclipse-temurin:21-jre

# Add metadata
LABEL maintainer="Ymid Ortega (https://github.com/YmidOrtega)"
LABEL description="CBOE BOE Protocol Simulator"
LABEL version="3.1.0"

# Install curl for healthchecks
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# Copy only the JAR file from builder
COPY --from=builder /app/target/boe-simulator-*.jar /app/boe-simulator.jar

# Create data directory for RocksDB persistence
RUN mkdir -p /app/data && \
    chmod 755 /app/data

# Create non-root user for security (Debian syntax)
RUN groupadd -r appgroup && \
    useradd -r -g appgroup appuser && \
    chown -R appuser:appgroup /app

# Switch to non-root user
USER appuser

# Expose ports (BOEv2, BOEv3 unitized, convenience and secondary, REST API)
EXPOSE 8081 8082 8083 8084 9091

# Health check against the API port (PORT wins when the platform injects it)
HEALTHCHECK --interval=30s --timeout=10s --start-period=60s --retries=3 \
  CMD curl -f http://localhost:${PORT:-${API_PORT:-9091}}/api/health || exit 1

# Environment variables with defaults
ENV DEMO_MODE=true \
    BOE_PORT=8081 \
    BOE3_UNITIZED_PORT=8082 \
    BOE3_CONVENIENCE_PORT=8083 \
    BOE3_SECONDARY_PORT=8084 \
    API_PORT=9091

# Run the application
ENTRYPOINT ["java", \
            "-Djava.security.egd=file:/dev/./urandom", \
            "-XX:+UseContainerSupport", \
            "-XX:MaxRAMPercentage=75.0", \
            "-jar", \
            "boe-simulator.jar"]

# Optional: Add JVM debugging (uncomment if needed)
# ENTRYPOINT ["java", \
#             "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005", \
#             "-jar", \
#             "boe-simulator.jar"]
# EXPOSE 5005
