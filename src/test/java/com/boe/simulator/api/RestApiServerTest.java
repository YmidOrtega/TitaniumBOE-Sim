package com.boe.simulator.api;

import com.boe.simulator.bot.MarketSimulator;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.Trade;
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
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RestApiServerTest {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String AUTH = "Basic " + Base64.getEncoder()
            .encodeToString("TRD1:Pass1234".getBytes(StandardCharsets.UTF_8));

    private static final String DESK = "Basic " + Base64.getEncoder()
            .encodeToString("DESK:Pass1234".getBytes(StandardCharsets.UTF_8));
    private static final Trade TRADE = new Trade(7L, "AAPL", 1L, "B1", "TRD1", 2L, "S1", "other",
            10, new BigDecimal("100.00"), Instant.parse("2026-12-11T15:00:00Z"), (byte) 1, "", Side.BUY);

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
        when(users.findByUsername("DESK"))
                .thenReturn(Optional.of(PersistedUser.create("DESK", PasswordHasher.hash("Pass1234"))));
        when(trades.findById(7L)).thenReturn(Optional.of(TRADE));
        when(trades.findById(9L)).thenReturn(Optional.of(TRADE.busted()));

        int port;
        try (ServerSocket probe = new ServerSocket(0)) {
            port = probe.getLocalPort();
        }
        server = new RestApiServer(port, orderManager, orders, trades, new AuthenticationService(users), engine,
                new MarketSimulator(orderManager, engine, trades), "DESK");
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

    private static HttpRequest.Builder tradeDesk(String path, String auth, String json) {
        return at(path).header("Authorization", auth).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
    }

    @Test
    void theTradeDesk_bustsAndCorrects_andAnswersEveryOtherCaseWithItsStatus() throws Exception {
        assertEquals(403, send(tradeDesk("/api/trades/7/bust", AUTH, "")).statusCode(), "Only the desk user");

        HttpResponse<String> corrected = send(tradeDesk("/api/trades/7/correct", DESK, "{\"price\":99.50,\"size\":8}"));
        assertEquals(200, corrected.statusCode());
        assertTrue(corrected.body().contains("\"status\":\"CORRECTED\""), corrected.body());
        assertTrue(corrected.body().contains("\"quantity\":8"), corrected.body());

        assertTrue(send(tradeDesk("/api/trades/7/bust", DESK, "")).body().contains("\"status\":\"BUSTED\""));
        assertEquals(404, send(tradeDesk("/api/trades/8/bust", DESK, "")).statusCode());
        assertEquals(409, send(tradeDesk("/api/trades/9/bust", DESK, "")).statusCode());
        assertEquals(400, send(tradeDesk("/api/trades/7/correct", DESK, "{\"size\":11}")).statusCode());
        assertEquals(400, send(tradeDesk("/api/trades/x/bust", DESK, "")).statusCode());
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

    private static final class Feed implements WebSocket.Listener {
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private final WebSocket socket;

        Feed(String query) throws Exception {
            socket = HTTP.newWebSocketBuilder().buildAsync(URI.create(base.replace("http", "ws") + "/ws/feed" + query), this)
                    .get(5, TimeUnit.SECONDS);
            await("connected");
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                messages.add(partial.toString());
                partial.setLength(0);
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            closed.complete(code);
            return null;
        }

        void send(String json) throws Exception { socket.sendText(json, true).get(5, TimeUnit.SECONDS); }

        /** Everything up to the first message with this text. */
        List<String> await(String text) throws InterruptedException {
            List<String> seen = new ArrayList<>();
            while (true) {
                String message = messages.poll(5, TimeUnit.SECONDS);
                assertNotNull(message, "No '" + text + "' after " + seen);
                seen.add(message);
                if (message.contains(text)) return seen;
            }
        }
    }

    @Test
    void orderStatusNeedsALogin_whileTradesStayPublic() throws Exception {
        Feed impostor = new Feed("?username=TRD1");
        impostor.send("{\"action\":\"subscribe\",\"symbol\":\"AAPL\"}");
        impostor.await("subscribed");
        Feed owner = new Feed("");
        owner.send("{\"action\":\"login\",\"username\":\"TRD1\",\"password\":\"Pass1234\"}");
        owner.await("logged_in");

        HttpResponse<String> crossing = send(postOrder("""
                {"symbol":"AAPL","side":"BUY","orderQty":1,"price":999.00,"orderType":"LIMIT","capacity":"CUSTOMER"}
                """));
        assertEquals(201, crossing.statusCode(), crossing.body());

        owner.await("order_status");
        impostor.send("{\"action\":\"ping\"}");
        String seen = String.join("", impostor.await("pong"));
        assertTrue(seen.contains("\"trade\""), seen);
        assertFalse(seen.contains("order_status"), seen);
        impostor.socket.abort();
        owner.socket.abort();
    }

    @Test
    void aFailedFeedLogin_closesTheConnection() throws Exception {
        for (String login : List.of("{\"action\":\"login\",\"username\":\"TRD1\",\"password\":\"wrong\"}",
                "{\"action\":\"login\",\"username\":\"TRD1\"}")) {
            Feed feed = new Feed("");
            feed.send(login);
            feed.await("Invalid credentials");
            assertEquals(1008, feed.closed.get(5, TimeUnit.SECONDS));
        }
    }
}
