package com.boe.simulator.api;

import com.boe.simulator.bot.MarketSimulator;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.OrderRepository;
import com.boe.simulator.server.order.OrderValidator;
import com.boe.simulator.server.persistence.model.PersistedUser;
import com.boe.simulator.server.persistence.repository.UserRepository;
import com.boe.simulator.server.persistence.util.PasswordHasher;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// Boots the real Javalin server on a free port, with in-memory repositories
class RestApiServerTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String AUTH = "Basic " + Base64.getEncoder()
            .encodeToString("TRD1:Pass1234".getBytes(StandardCharsets.UTF_8));

    private static RestApiServer server;
    private static String base;

    @BeforeAll
    static void start() throws IOException {
        OrderRepository orders = mock(OrderRepository.class);
        TradeRepository trades = mock(TradeRepository.class);
        MatchingEngine engine = new MatchingEngine(orders, trades);
        OrderManager orderManager = new OrderManager(orders, new OrderValidator(), engine);

        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername("TRD1"))
                .thenReturn(Optional.of(PersistedUser.create("TRD1", PasswordHasher.hash("Pass1234"))));

        int port;
        try (ServerSocket probe = new ServerSocket(0)) {
            port = probe.getLocalPort();
        }
        server = new RestApiServer(port, orderManager, orders, trades, new AuthenticationService(users), engine,
                new MarketSimulator(orderManager, engine, trades));
        server.start();
        base = "http://localhost:" + port;
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest.Builder at(String path) {
        return HttpRequest.newBuilder(URI.create(base + path));
    }

    private static HttpRequest.Builder postOrder(String json) {
        return at("/api/orders").header("Authorization", AUTH).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
    }

    @Test
    void publicRoutesAndDocsAreServed() throws Exception {
        assertTrue(server.isRunning());
        assertEquals(200, send(at("/api/health")).statusCode());
        assertEquals(302, send(at("/")).statusCode());
        assertEquals(200, send(at("/api/docs")).statusCode());
        assertEquals(200, send(at("/api/swagger")).statusCode());
        assertTrue(send(at("/openapi")).body().contains("\"openapi\""));
        assertEquals(200, send(at("/scalar/standalone.js")).statusCode(), "Static bundle from the classpath");
        assertTrue(send(at("/api/symbols/AAPL")).body().contains("AAPL"), "Seeded market is visible");
    }

    @Test
    void protectedRoutesNeedCredentials() throws Exception {
        assertEquals(401, send(at("/api/orders/active")).statusCode());
        assertEquals(200, send(at("/api/orders/active").header("Authorization", AUTH)).statusCode());
        assertEquals(200, send(at("/api/positions").header("Authorization", AUTH)).statusCode());
        assertEquals(200, send(at("/api/simulator/status").header("Authorization", AUTH)).statusCode());
    }

    @Test
    void corsPreflightIsAnsweredWithoutCredentials() throws Exception {
        HttpResponse<String> preflight = send(at("/api/orders")
                .header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "POST")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()));

        assertEquals(204, preflight.statusCode());
        assertEquals(Optional.of("http://localhost:5173"), preflight.headers().firstValue("Access-Control-Allow-Origin"));
    }

    @Test
    void ordersAreAcceptedAndBadBodiesRejected() throws Exception {
        assertEquals(201, send(postOrder("""
                {"symbol":"AAPL","side":"BUY","orderQty":10,"price":100.00,"orderType":"LIMIT","capacity":"CUSTOMER"}
                """)).statusCode());
        assertEquals(400, send(postOrder("{bad")).statusCode(), "Malformed JSON is the client's mistake");
        assertEquals(400, send(postOrder("""
                {"symbol":"AAPL","side":"BUY","orderQty":-5,"price":1,"orderType":"LIMIT","capacity":"CUSTOMER"}
                """)).statusCode());
    }

    @Test
    void webSocketGreetsTheClient() throws Exception {
        CompletableFuture<String> greeting = new CompletableFuture<>();
        WebSocket ws = HTTP.newWebSocketBuilder()
                .buildAsync(URI.create(base.replace("http", "ws") + "/ws/feed"), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
                        greeting.complete(data.toString());
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        assertTrue(greeting.get(5, TimeUnit.SECONDS).contains("\"connected\""));
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
    }
}
