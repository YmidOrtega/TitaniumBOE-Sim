package com.boe.simulator.api;

import com.boe.simulator.api.config.OpenApiHandler;
import com.boe.simulator.api.config.ScalarHandler;
import com.boe.simulator.api.config.SwaggerHandler;
import com.boe.simulator.api.controller.*;
import com.boe.simulator.api.middleware.AuthenticationFilter;
import com.boe.simulator.api.middleware.CorsFilter;
import com.boe.simulator.api.middleware.ErrorHandler;
import com.boe.simulator.api.service.*;
import com.boe.simulator.api.websocket.WebSocketHandler;
import com.boe.simulator.api.websocket.WebSocketService;
import com.boe.simulator.bot.MarketSimulator;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.OrderRepository;
import io.javalin.Javalin;
import io.javalin.compression.CompressionStrategy;
import io.javalin.http.staticfiles.Location;

import java.util.logging.Level;
import java.util.logging.Logger;

public class RestApiServer {
    private static final Logger LOGGER = Logger.getLogger(RestApiServer.class.getName());

    private final int port;
    private final OrderManager orderManager;
    private final OrderRepository orderRepository;
    private final TradeRepository tradeRepository;
    private final AuthenticationService authService;
    private final MatchingEngine matchingEngine;
    private final WebSocketService webSocketService;
    private final MarketSimulator marketSimulator;

    private Javalin app;
    private boolean running = false;

    public RestApiServer(
            int port,
            OrderManager orderManager,
            OrderRepository orderRepository,
            TradeRepository tradeRepository,
            AuthenticationService authService,
            MatchingEngine matchingEngine,
            MarketSimulator marketSimulator
    ) {
        this.port = port;
        this.orderManager = orderManager;
        this.orderRepository = orderRepository;
        this.tradeRepository = tradeRepository;
        this.authService = authService;
        this.matchingEngine = matchingEngine;
        this.marketSimulator = marketSimulator;
        this.webSocketService = new WebSocketService();
    }

    public void start() {
        if (running) {
            LOGGER.warning("REST API Server is already running");
            return;
        }

        LOGGER.log(Level.INFO, "Starting REST API Server on port {0}...", port);

        // Seed market data
        MarketDataSeeder seeder = new MarketDataSeeder(matchingEngine, orderRepository);
        seeder.seedMarket();

        // Create services
        OrderService orderService = new OrderService(orderManager, orderRepository);
        PositionService positionService = new PositionService(tradeRepository);
        TradeService tradeService = new TradeService(tradeRepository);
        SymbolService symbolService = new SymbolService();

        // Create controllers
        OrderController orderController = new OrderController(orderService);
        PositionController positionController = new PositionController(positionService);
        TradeController tradeController = new TradeController(tradeService);
        SymbolController symbolController = new SymbolController(matchingEngine, symbolService);
        BotController botController = new BotController(marketSimulator);
        AuthController authController = new AuthController(authService);

        // Create an authentication filter
        AuthenticationFilter authFilter = new AuthenticationFilter(authService);

        // Configure WebSocket service in OrderManager and MatchingEngine
        orderManager.setWebSocketService(webSocketService);
        matchingEngine.setWebSocketService(webSocketService);

        WebSocketHandler wsHandler = new WebSocketHandler(webSocketService);

        // Javalin 7 takes every route up front, inside the config
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;
            config.http.compressionStrategy = CompressionStrategy.NONE;  // gzip set a wrong Content-Length on static files
            config.staticFiles.add(staticFiles -> {
                staticFiles.hostedPath = "/";
                staticFiles.directory  = "/static";
                staticFiles.location   = Location.CLASSPATH;
            });

            var routes = config.routes;
            routes.before(new CorsFilter());
            ErrorHandler.configure(routes);

            // Public routes
            routes.get("/api/health", ctx -> ctx.json(new HealthResponse(
                    "healthy",
                    System.currentTimeMillis(),
                    orderManager.getActiveOrderCount(),
                    matchingEngine.getTotalMatches()
            )));
            routes.get("/", ctx -> ctx.redirect("/api/docs"));
            routes.ws("/ws/feed", wsHandler::configure);

            // API documentation: Scalar UI, OpenAPI spec, Swagger UI
            routes.get("/api/docs", ScalarHandler.getHandler());
            routes.get("/openapi", ctx -> OpenApiHandler.handle(ctx, port));
            routes.get("/api/swagger", SwaggerHandler::handle);

            routes.get("/api/symbols", symbolController::getSymbols);
            routes.get("/api/symbols/{symbol}", symbolController::getSymbol);

            // Auth endpoints
            routes.post("/api/auth/login",    authController::login);
            routes.post("/api/auth/register", authController::register);
            routes.before("/api/auth/me",     authFilter);
            routes.get("/api/auth/me",        authController::me);

            // Protected routes
            routes.before("/api/orders*", authFilter);
            routes.before("/api/positions*", authFilter);
            routes.before("/api/trades*", authFilter);
            routes.before("/api/simulator*", authFilter);

            // Order endpoints
            routes.post("/api/orders", orderController::submitOrder);
            routes.get("/api/orders/active", orderController::getActiveOrders);
            routes.get("/api/orders/{clOrdID}", orderController::getOrder);
            routes.delete("/api/orders/{clOrdID}", orderController::cancelOrder);

            // Position endpoints
            routes.get("/api/positions", positionController::getPositions);
            routes.get("/api/positions/{symbol}", positionController::getPosition);

            // Trade endpoints
            routes.get("/api/trades/recent", tradeController::getRecentTrades);
            routes.get("/api/trades/symbol/{symbol}", tradeController::getTradesBySymbol);
            routes.get("/api/trades/my", tradeController::getUserTrades);

            // Bot management endpoints
            routes.get("/api/simulator/status", botController::getSimulatorStatus);
            routes.get("/api/simulator/bots", botController::getAllBots);
            routes.get("/api/simulator/bots/{botId}", botController::getBot);
            routes.post("/api/simulator/bots/{botId}/start", botController::startBot);
            routes.post("/api/simulator/bots/{botId}/stop", botController::stopBot);
            routes.post("/api/simulator/start", botController::startSimulator);
            routes.post("/api/simulator/stop", botController::stopSimulator);
        });

        app.start(port);
        webSocketService.startCleanup();
        running = true;

        LOGGER.log(Level.INFO, "✓ REST API Server started successfully on http://localhost:{0}", port);
        LOGGER.log(Level.INFO, "✓ WebSocket available at ws://localhost:{0}/ws/feed", port);
        LOGGER.log(Level.INFO, "✓ API Documentation available at http://localhost:{0}/api/docs (Scalar)", port);
        LOGGER.log(Level.INFO, "✓ OpenAPI Specification at http://localhost:{0}/openapi", port);
        LOGGER.log(Level.INFO, "✓ Swagger UI at http://localhost:{0}/api/swagger", port);
        printEndpoints();
    }

    public void stop() {
        if (!running) {
            LOGGER.warning("REST API Server is not running");
            return;
        }

        LOGGER.info("Stopping REST API Server...");

        webSocketService.stopCleanup();
        if (app != null) app.stop();

        running = false;
        LOGGER.info("✓ REST API Server stopped");
    }

    public boolean isRunning() {
        return running;
    }

    private void printEndpoints() {
        LOGGER.info("========== REST API Endpoints ==========");
        LOGGER.info("DOCUMENTATION:");
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/docs (Scalar UI)", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/swagger (Swagger UI)", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/openapi (OpenAPI Spec)", port);
        LOGGER.info("");
        LOGGER.info("PUBLIC:");
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/health", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/symbols", port);
        LOGGER.info("");
        LOGGER.info("AUTHENTICATED (Basic Auth):");
        LOGGER.log(Level.INFO, "  POST   http://localhost:{0}/api/orders", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/orders/active", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/orders/{{clOrdID}}", port);
        LOGGER.log(Level.INFO, "  DELETE http://localhost:{0}/api/orders/{{clOrdID}}", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/positions", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/positions/{{symbol}}", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/trades/recent", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/trades/symbol/{{symbol}}", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/trades/my", port);
        LOGGER.info("");
        LOGGER.info("WEBSOCKET:");
        LOGGER.log(Level.INFO, "  WS     ws://localhost:{0}/ws/feed", port);
        LOGGER.info("");
        LOGGER.info("SIMULATOR (Admin):");
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/simulator/status", port);
        LOGGER.log(Level.INFO, "  GET    http://localhost:{0}/api/simulator/bots", port);
        LOGGER.log(Level.INFO, "  POST   http://localhost:{0}/api/simulator/start", port);
        LOGGER.log(Level.INFO, "  POST   http://localhost:{0}/api/simulator/stop", port);
        LOGGER.info("========================================");
    }

    private record HealthResponse(
            String status,
            long timestamp,
            int activeOrders,
            long totalMatches
    ) {}
}