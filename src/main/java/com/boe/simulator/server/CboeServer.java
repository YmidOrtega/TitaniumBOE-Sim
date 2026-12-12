package com.boe.simulator.server;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.api.RestApiServer;
import com.boe.simulator.bot.MarketSimulator;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.config.PortAttributes;
import com.boe.simulator.server.config.ServerConfiguration;
import com.boe.simulator.server.connection.ClientConnectionHandler;
import com.boe.simulator.server.connection.V3ConnectionHandler;
import com.boe.simulator.server.session.BoeConnection;
import com.boe.simulator.server.error.ErrorHandler;
import com.boe.simulator.server.matching.TradeRepositoryService;
import com.boe.simulator.protocol.message.LogoutResponseMessage;
import com.boe.simulator.server.metrics.HealthMetrics;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.OrderRepository;
import com.boe.simulator.server.persistence.RocksDBManager;
import com.boe.simulator.server.persistence.repository.SessionRepository;
import com.boe.simulator.server.persistence.repository.StatisticsRepository;
import com.boe.simulator.server.persistence.service.SessionRepositoryService;
import com.boe.simulator.server.persistence.service.StatisticsGeneratorService;
import com.boe.simulator.server.persistence.service.StatisticsRepositoryService;
import com.boe.simulator.server.ratelimit.RateLimiter;
import com.boe.simulator.server.session.ClientSessionManager;

public class CboeServer {
    // Exchange close, 17:30 ET (spec: Logout Message Fields)
    static final ZoneId MARKET_ZONE = com.boe.simulator.server.config.TradingDay.MARKET_ZONE;
    static final LocalTime MARKET_CLOSE = com.boe.simulator.server.config.TradingDay.MARKET_CLOSE;

    private static final Logger LOGGER = Logger.getLogger(CboeServer.class.getName());

    public static final int DEFAULT_API_PORT = 9091;
    public static final int DEFAULT_BOE_PORT = 8081;
    public static final int DEFAULT_BOE3_UNITIZED_PORT = 8082;
    static final int DEFAULT_BOE3_CONVENIENCE_PORT = 8083;
    static final int DEFAULT_BOE3_SECONDARY_PORT = 8084;

    public static int resolveApiPort() {
        return Integer.parseInt(
                System.getenv().getOrDefault("PORT",
                System.getenv().getOrDefault("API_PORT", String.valueOf(DEFAULT_API_PORT))));
    }

    static ServerConfiguration configurationFrom(Map<String, String> env) {
        String defaultEfid = env.get("BOE_DEFAULT_EFID");
        return ServerConfiguration.builder()
                .host("0.0.0.0")
                .port(port(env, "BOE_PORT", DEFAULT_BOE_PORT))
                .boeV3Ports(port(env, "BOE3_UNITIZED_PORT", DEFAULT_BOE3_UNITIZED_PORT),
                        port(env, "BOE3_CONVENIENCE_PORT", DEFAULT_BOE3_CONVENIENCE_PORT),
                        port(env, "BOE3_SECONDARY_PORT", DEFAULT_BOE3_SECONDARY_PORT))
                .portAttributes(PortAttributes.SPEC_DEFAULTS.withDefaults(null,
                        defaultEfid == null || defaultEfid.isBlank() ? null : defaultEfid.strip(), null))
                .tradeDeskUser(env.get("BOE_TRADE_DESK_USER"))
                .maxConnections(10_000)
                .logLevel(Level.INFO)
                .build();
    }

    /** 0 keeps a BOEv3 port closed. */
    private static int port(Map<String, String> env, String variable, int defaultPort) {
        return Integer.parseInt(env.getOrDefault(variable, String.valueOf(defaultPort)));
    }

    private final ServerConfiguration config;
    private final int apiPort;
    private final ExecutorService clientExecutor;
    private final AtomicBoolean running;
    private final AtomicInteger activeConnections;
    private final AtomicInteger connectionIds = new AtomicInteger(0);
    private final RocksDBManager dbManager;
    private final AuthenticationService authService;
    private final ClientSessionManager sessionManager;
    private final ErrorHandler errorHandler;
    private final RateLimiter rateLimiter;
    private final HealthMetrics healthMetrics;
    private final StatisticsGeneratorService statisticsGenerator;
    private final OrderManager orderManager;
    private final MarketSimulator marketSimulator;
    private final RestApiServer restApiServer;

    @FunctionalInterface
    private interface HandlerFactory {
        BoeConnection create(Socket socket, int connectionId) throws IOException;
    }

    private record Listener(String name, ServerSocket socket, Thread acceptor) {}

    private final List<Listener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    public CboeServer(ServerConfiguration config) {
        this.config = config;
        this.clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.running = new AtomicBoolean(false);
        this.activeConnections = new AtomicInteger(0);
        this.dbManager = RocksDBManager.getInstance(
                System.getProperty("cboe.db.path", "./data/cboe_server"));

        LOGGER.info("Initializing persistence layer...");

        SessionRepository sessionRepo = new SessionRepositoryService(dbManager);
        StatisticsRepository statsRepo = new StatisticsRepositoryService(dbManager);

        this.authService = new AuthenticationService(dbManager);
        this.sessionManager = new ClientSessionManager(sessionRepo);
        this.errorHandler = new ErrorHandler();
        this.rateLimiter = new RateLimiter(config.getRateLimitPerSecond());
        this.healthMetrics = new HealthMetrics();
        this.orderManager = new OrderManager(dbManager);
        this.orderManager.setSessionManager(sessionManager);
        this.orderManager.setMaxOpenOrdersPerSession(config.getMaxOpenOrdersPerSession());
        this.orderManager.setPortAttributes(config.getPortAttributes());

        this.statisticsGenerator = new StatisticsGeneratorService(
                sessionRepo,
                statsRepo,
                sessionManager,
                errorHandler
        );

        TradeRepositoryService tradeRepository = new TradeRepositoryService(dbManager);
        this.marketSimulator = new MarketSimulator(
                orderManager,
                orderManager.getMatchingEngine(),
                tradeRepository
        );

        OrderRepository orderRepo = orderManager.getOrderRepository();

        this.apiPort = resolveApiPort();

        this.restApiServer = new RestApiServer(
                apiPort,
                orderManager,
                orderRepo,
                tradeRepository,
                authService,
                orderManager.getMatchingEngine(),
                marketSimulator,
                config.getTradeDeskUser()
        );

        LOGGER.setLevel(config.getLogLevel());
        LOGGER.log(Level.INFO, "CboeServer initialized with configuration: {0}", config);
        LOGGER.log(Level.INFO, "Database: {0}", dbManager.getDbPath());
        LOGGER.log(Level.INFO, "RocksDB initialized at: {0}", dbManager.getDbPath());
        LOGGER.log(Level.INFO, "Users in database: {0}", authService.getUserCount());
        LOGGER.log(Level.INFO, "Session persistence: ENABLED");
        LOGGER.log(Level.INFO, "OrderManager with MatchingEngine: ENABLED");
    }

    public void start() throws IOException {
        if (running.get()) {
            LOGGER.warning("Server is already running");
            return;
        }

        LOGGER.info("Starting CBOE Server...");

        restApiServer.start();

        LOGGER.log(Level.INFO, "✓ CBOE Server started successfully on {0}:{1}", new Object[]{config.getHost(), config.getPort()});
        LOGGER.log(Level.INFO, "✓ REST API available on http://localhost:{0}", apiPort);

        running.set(true);
        listen("BOEv2", config.getPort(), (socket, id) -> new ClientConnectionHandler(
                socket, id, config, authService, sessionManager, errorHandler, rateLimiter, orderManager, healthMetrics));
        listen("BOEv3 unitized", config.getV3UnitizedPort(), (socket, id) -> new V3ConnectionHandler(
                socket, id, V3ConnectionHandler.PortKind.UNITIZED, config, authService, sessionManager, orderManager, healthMetrics));
        listen("BOEv3 convenience", config.getV3ConveniencePort(), (socket, id) -> new V3ConnectionHandler(
                socket, id, V3ConnectionHandler.PortKind.CONVENIENCE, config, authService, sessionManager, orderManager, healthMetrics));
        listen("BOEv3 secondary (deep replay)", config.getV3SecondaryPort(), (socket, id) -> new V3ConnectionHandler(
                socket, id, V3ConnectionHandler.PortKind.SECONDARY, config, authService, sessionManager, orderManager, healthMetrics));

        LOGGER.log(Level.INFO, "✓ CBOE Server started successfully on {0}:{1}",
                new Object[]{config.getHost(), config.getPort()});
        LOGGER.log(Level.INFO, "✓ Ready to accept connections (max: {0})", config.getMaxConnections());

        statisticsGenerator.start();
        LOGGER.info("✓ Statistics generator started");

        if (config.isMarketSimulatorEnabled()) {
            marketSimulator.initializeDefaultBots();
            marketSimulator.start();
            LOGGER.info("✓ Market Simulator started");
        }

        running.set(true);
        LOGGER.info("✓ CBOE Server started successfully");
    }

    private void listen(String name, int port, HandlerFactory factory) throws IOException {
        if (port == 0) return;
        ServerSocket socket = new ServerSocket(port);
        try {
            socket.setSoTimeout(1000); // 1-second timeout for accept()
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        Thread acceptor = Thread.ofVirtual().name("acceptor-" + port).start(() -> acceptConnections(name, socket, factory));
        listeners.add(new Listener(name, socket, acceptor));
        LOGGER.log(Level.INFO, "✓ {0} port listening on {1}", new Object[]{name, String.valueOf(port)});
    }

    private void acceptConnections(String name, ServerSocket serverSocket, HandlerFactory factory) {
        while (running.get()) {
            try {
                Socket clientSocket = serverSocket.accept();

                if (activeConnections.get() >= config.getMaxConnections()) {
                    LOGGER.log(Level.WARNING, "Connection limit reached ({0}), rejecting connection from {1}", new Object[]{
                        config.getMaxConnections(),
                            clientSocket.getRemoteSocketAddress()
                    });
                    clientSocket.close();
                    continue;
                }

                clientSocket.setSoTimeout(config.getConnectionTimeout());
                clientSocket.setTcpNoDelay(true);

                activeConnections.incrementAndGet();
                int connectionId = connectionIds.incrementAndGet();
                LOGGER.log(Level.INFO, "✓ New {0} connection accepted [ID: {1}] from {2} (Active: {3}/{4})", new Object[]{
                    name, connectionId, clientSocket.getRemoteSocketAddress(), activeConnections.get(), config.getMaxConnections()
                });

                clientExecutor.submit(() -> handleClient(clientSocket, connectionId, factory));
            } catch (SocketTimeoutException ignored) {
                // accept() timed out after 1 s
            } catch (IOException e) {
                if (running.get()) LOGGER.log(Level.SEVERE, "Error accepting connection", e);
            }
        }

        LOGGER.log(Level.INFO, "{0} acceptor stopped", name);
    }

    private void handleClient(Socket socket, int connectionId, HandlerFactory factory) {
        BoeConnection handler = null;
        try {
            handler = factory.create(socket, connectionId);
            sessionManager.registerHandler(handler);
            healthMetrics.updatePeakConnections(activeConnections.get());
            ((Runnable) handler).run();
        } catch (Exception e) {
            errorHandler.handleError(connectionId, "Handler error", e);
            LOGGER.log(Level.SEVERE, e, () -> "[Connection " + connectionId + "] Error in handler");
        } finally {
            if (handler != null) sessionManager.unregisterHandler(handler);

            activeConnections.decrementAndGet();
            LOGGER.log(Level.INFO, "[Connection {0}] Handler terminated (Active: {1})", new Object[]{
                    connectionId, activeConnections.get()});
        }
    }

    public void stop() {
        if (!running.get()) {
            LOGGER.warning("Server is not running");
            return;
        }

        LOGGER.info("Stopping CBOE Server...");

        if (marketSimulator.isRunning()) {
            marketSimulator.stop();
            LOGGER.info("✓ Market Simulator stopped");
        }

        running.set(false);

        for (Listener listener : listeners) {
            try {
                listener.socket().close();
                listener.acceptor().join(5000);
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, e, () -> "Error closing the " + listener.name() + " server socket");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOGGER.warning("Interrupted while waiting for the acceptors");
            }
        }
        listeners.clear();

        LOGGER.info("✓ CBOE Server stopped");
    }

    public void shutdown() {
        LOGGER.info("======= SERVER SHUTDOWN INITIATED =======");

        try {
            try {
                LOGGER.info(healthMetrics.getHealthSummary());
                LOGGER.log(Level.INFO, "Error stats: Errors={0}, Warnings={1}, Recoveries={2}", new Object[]{
                        errorHandler.getTotalErrors(),
                        errorHandler.getTotalWarnings(),
                        errorHandler.getTotalRecoveries()
                });
                LOGGER.log(Level.INFO, "Users in database: {0}", authService.getUserCount());

                if (dbManager != null && !dbManager.isClosed()) {
                    sessionManager.printSessionSummary();
                    orderManager.printStatistics();
                }
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Could not print statistics during shutdown", e);
            }

            if (restApiServer != null) {
                try {
                    restApiServer.stop();
                } catch (Exception e) {
                    LOGGER.log(Level.WARNING, "Error stopping REST API", e);
                }
            }

            stop();

            marketSimulator.shutdown();

            try {
                orderManager.setMarketClosed(true);
                sessionManager.logoutAll(LogoutResponseMessage.REASON_ADMIN_LOGOUT, "Server shutting down");
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Error disconnecting sessions", e);
            }

            clientExecutor.shutdown();
            try {
                if (!clientExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                    LOGGER.warning("Executor did not terminate in time, forcing shutdown...");
                    clientExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                clientExecutor.shutdownNow();
            }

            try {
                orderManager.getOrderRepository().stopAsyncPersistence();
                LOGGER.info("✓ Async persistence queue flushed");
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Error flushing persistence queue", e);
            }

            LOGGER.info("Closing persistence layer...");
            if (dbManager != null && !dbManager.isClosed()) {
                try {
                    dbManager.close();
                    LOGGER.info("✓ Database closed successfully");
                } catch (Exception e) {
                    LOGGER.log(Level.WARNING, "Error closing database", e);
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error during shutdown", e);
        } finally {
            LOGGER.info("✓ CBOE Server shutdown complete");
            LOGGER.info("=========================================");
        }
    }

    public void performDailyReset() {
        LOGGER.info("======= DAILY RESET STARTED =======");
        try {
            orderManager.setMarketClosed(true);
            if (config.getPortAttributes().doneForDayRestatements()) orderManager.restateDoneForDay();
            sessionManager.logoutAll(LogoutResponseMessage.REASON_END_OF_DAY, "End of day");
            orderManager.rollToNextDay();

            dbManager.clearColumnFamily(com.boe.simulator.server.persistence.RocksDBManager.CF_TRADES);
            dbManager.clearColumnFamily(com.boe.simulator.server.persistence.RocksDBManager.CF_SESSIONS);
            sessionManager.getSessionStates().clear();

            LOGGER.info("Daily reset complete: Day orders expired, GTC/GTD carried; trades and sessions cleared. Users and config preserved.");
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Daily reset failed", e);
        } finally {
            orderManager.setMarketClosed(false);
        }
        LOGGER.info("======= DAILY RESET FINISHED =======");
    }

    public boolean isRunning() {
        return running.get();
    }

    public int getActiveConnections() {
        return activeConnections.get();
    }

    public OrderManager getOrderManager() {
        return orderManager;
    }

    static long secondsUntilNextClose(ZonedDateTime now) {
        ZonedDateTime local = now.withZoneSameInstant(MARKET_ZONE);
        ZonedDateTime close = local.with(MARKET_CLOSE);
        if (!close.isAfter(local)) close = local.toLocalDate().plusDays(1).atTime(MARKET_CLOSE).atZone(MARKET_ZONE);
        return Duration.between(now, close).getSeconds();
    }

    private static void scheduleNextClose(ScheduledExecutorService scheduler, CboeServer server) {
        long delay = secondsUntilNextClose(ZonedDateTime.now());
        scheduler.schedule(() -> {
            server.performDailyReset();
            scheduleNextClose(scheduler, server);
        }, delay, TimeUnit.SECONDS);
        LOGGER.log(Level.INFO, "End of day scheduled in {0}s (17:30 America/New_York)", delay);
    }

    private static String portOrOff(String host, int port) {
        return port == 0 ? "off" : host + ":" + port;
    }

    public static void main(String[] args) {
        ServerConfiguration config = configurationFrom(System.getenv());

        CboeServer server = new CboeServer(config);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n\nShutdown signal received...");
            server.shutdown();
        }));

        try {
            server.start();
            
            String demoMode = System.getProperty("DEMO_MODE", System.getenv().getOrDefault("DEMO_MODE", "false"));
            boolean isDemoMode = "true".equalsIgnoreCase(demoMode);
            
            System.out.printf("""
                    ╔════════════════════════════════════════════════════════════╗
                    ║         CBOE Server + REST API - RUNNING                   ║
                    ╠════════════════════════════════════════════════════════════╣
                    ║  BOEv2: %-51s║
                    ║  BOEv3 unitized: %-42s║
                    ║  BOEv3 convenience: %-39s║
                    ║  BOEv3 secondary: %-41s║
                    ║  Default EFID: %-44s║
                    ║  Trade Desk: %-46s║
                    ║  REST API: %-48s║
                    ║  Max Connections: %-41d║
                    ║  Persistence: ENABLED                                      ║
                    ║  Matching Engine: ENABLED                                  ║
                    ║  DEMO Mode: %-47s║
                    ║                                                            ║
                    ║  API Documentation: %-39s║
                    ║  Swagger UI: %-46s║
                    ║  OpenAPI Spec: %-44s║
                    ║                                                            ║
                    ║  Press Ctrl+C to stop the server                           ║
                    ╚════════════════════════════════════════════════════════════╝
                    %n""",
                    config.getHost() + ":" + config.getPort(),
                    portOrOff(config.getHost(), config.getV3UnitizedPort()),
                    portOrOff(config.getHost(), config.getV3ConveniencePort()),
                    portOrOff(config.getHost(), config.getV3SecondaryPort()),
                    config.getPortAttributes().defaultClearingFirm() != null ? config.getPortAttributes().defaultClearingFirm() : "none",
                    config.getTradeDeskUser() != null ? config.getTradeDeskUser() : "off",
                    "http://localhost:" + server.apiPort,
                    config.getMaxConnections(),
                    isDemoMode ? "TRUE" : "FALSE",
                    "http://localhost:" + server.apiPort + "/api/docs",
                    "http://localhost:" + server.apiPort + "/api/swagger",
                    "http://localhost:" + server.apiPort + "/openapi");

            ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
            scheduler.scheduleAtFixedRate(() -> {
                if (server.isRunning()) LOGGER.log(Level.INFO, "Server status - Active connections: {0}", server.getActiveConnections());
            }, 0, 10, TimeUnit.SECONDS);

            ScheduledExecutorService dailyResetScheduler = Executors.newSingleThreadScheduledExecutor(
                    r -> Thread.ofVirtual().name("daily-reset").unstarted(r));
            scheduleNextClose(dailyResetScheduler, server);
            dailyResetScheduler.scheduleAtFixedRate(() -> {
                try {
                    server.getOrderManager().expireOrders(com.boe.simulator.protocol.types.BoeTime.nowEpochNanos());
                } catch (Exception e) {
                    LOGGER.log(Level.WARNING, "GTD expiry sweep failed", e);
                }
            }, 1, 1, TimeUnit.SECONDS);

            try {
                server.listeners.getFirst().acceptor().join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            scheduler.shutdownNow();
            dailyResetScheduler.shutdownNow();
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, "Server I/O error", e);
            server.shutdown();
        } catch (RuntimeException e) {
            LOGGER.log(Level.SEVERE, "Unexpected server runtime error", e);
            server.shutdown();
        }
    }
}