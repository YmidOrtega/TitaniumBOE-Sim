package com.boe.simulator.api.websocket;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.channels.WritePendingException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import org.eclipse.jetty.websocket.api.Callback;
import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.auth.AuthenticationService;
import com.boe.simulator.server.matching.OrderBook;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;

import io.javalin.Javalin;
import io.javalin.http.servlet.JavalinWsServletContext;
import io.javalin.http.servlet.UpgradeRequestData;
import io.javalin.websocket.WsContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The feed is published off the matching path; book updates fold while one is in flight, and only watched ones go out. */
class WebSocketServiceFeedTest {
    private final WebSocketService service = new WebSocketService();

    @AfterEach
    void stop() {
        service.stop();
    }

    private Session watcher(String id, String symbol) {
        Session jetty = mock(Session.class);
        when(jetty.isOpen()).thenReturn(true);
        UpgradeRequestData data = mock(UpgradeRequestData.class);
        when(data.getSession()).thenReturn(jetty);
        when(data.getSessionId()).thenReturn(id);
        JavalinWsServletContext upgrade = mock(JavalinWsServletContext.class);
        when(upgrade.getExtractedData()).thenReturn(data);
        service.addSession(id, new WsContext(upgrade) {});
        if (symbol != null) service.subscribe(id, symbol);
        return jetty;
    }

    private static Trade trade(long id) {
        return new Trade(id, "AAPL", 1L, "B1", "TRD1", 2L, "S1", "TRD2",
                10, new BigDecimal("50.00"), Instant.parse("2026-12-11T15:00:00Z"), (byte) 1, "", Side.BUY);
    }

    @Test
    void anUnwatchedBookIsNeverSnapshotted() {
        watcher("other", "MSFT");
        OrderBook book = spy(new OrderBook("AAPL"));

        service.broadcastOrderBookUpdate("AAPL", book, 10);

        verify(book, after(200).never()).getSnapshot(anyInt());
    }

    @Test
    void aWatchedBookReachesItsSubscriber() {
        Session jetty = watcher("w", "AAPL");

        service.broadcastOrderBookUpdate("AAPL", new OrderBook("AAPL"), 10);

        verify(jetty, timeout(2_000)).sendText(contains("AAPL"), any());
    }

    @Test
    void changesDuringAPublishFoldIntoOneUpdate() throws Exception {
        watcher("w", "AAPL");
        CountDownLatch inFlight = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        OrderBook book = spy(new OrderBook("AAPL"));
        doAnswer(call -> {
            inFlight.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return call.callRealMethod();
        }).doCallRealMethod().when(book).getSnapshot(anyInt());

        service.broadcastOrderBookUpdate("AAPL", book, 10);
        assertTrue(inFlight.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 5; i++) service.broadcastOrderBookUpdate("AAPL", book, 10);
        release.countDown();

        verify(book, timeout(2_000).times(2)).getSnapshot(10);
        verify(book, after(200).times(2)).getSnapshot(10);
    }

    @Test
    void anOrderStatusReachesOnlyItsOwner() {
        Session subscriber = watcher("anonymous", "AAPL");
        Session owner = watcher("owner", null);
        service.logIn("owner", "TRD1");
        Session other = watcher("other", "AAPL");
        service.logIn("other", "TRD2");

        service.broadcastOrderStatus(Order.builder().clOrdID("C1").orderID(1).username("TRD1").side(Side.BUY).orderQty(10)
                .price(new BigDecimal("50.00")).ordType(OrdType.LIMIT).symbol("AAPL").build());

        verify(owner, timeout(2_000)).sendText(contains("C1"), any());
        verify(subscriber, never()).sendText(anyString(), any());
        verify(other, never()).sendText(anyString(), any());
    }

    @Test
    void tradesAreNeverFolded() {
        Session jetty = watcher("w", "AAPL");

        service.broadcastTrade(trade(1));
        service.broadcastTrade(trade(2));

        verify(jetty, timeout(2_000).times(2)).sendText(anyString(), any());
    }

    @Test
    void matchingNeverWaitsForASend() throws Exception {
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Session slow = watcher("slow", "AAPL");
        doAnswer(call -> {
            sending.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(slow).sendText(anyString(), any());

        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            service.broadcastTrade(trade(1));
            assertTrue(sending.await(500, TimeUnit.MILLISECONDS));
            service.broadcastTrade(trade(2));
        });
        release.countDown();

        verify(slow, timeout(2_000).times(2)).sendText(anyString(), any());
    }

    @Test
    void aClientTooSlowForTheFeed_isDisconnectedInsteadOfMissingTrades() {
        Session slow = watcher("slow", "AAPL");
        verify(slow).setMaxOutgoingFrames(WebSocketService.MAX_PENDING_MESSAGES);
        doAnswer(call -> {
            call.<Callback>getArgument(1).fail(new WritePendingException());
            return null;
        }).when(slow).sendText(anyString(), any());

        service.broadcastTrade(trade(1));

        verify(slow, timeout(2_000)).disconnect();
        assertEquals(0, service.getActiveSessionCount());
    }

    @Test
    void aBookUpdateAfterStopIsDroppedWithoutThrowing() {
        watcher("w", "AAPL");
        service.stop();

        assertDoesNotThrow(() -> service.broadcastOrderBookUpdate("AAPL", new OrderBook("AAPL"), 10));
    }

    /** Real sockets: the one that stops reading is cut off and the other receives every trade, in order. */
    @Test
    void aStalledClient_neverCostsTheOthersATrade() throws Exception {
        CountDownLatch subscribed = new CountDownLatch(2);
        WebSocketService counting = spy(service);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            subscribed.countDown();
            return result;
        }).when(counting).subscribe(anyString(), anyString());
        WebSocketHandler handler = new WebSocketHandler(counting, mock(AuthenticationService.class));
        Javalin app = Javalin.create(config -> config.routes.ws("/ws/feed", handler::configure)).start(0);
        try {
            subscriber(app.port(), new WebSocket.Listener() {
                @Override
                public void onOpen(WebSocket ws) {}
            });
            AtomicLong received = new AtomicLong();
            StringBuilder text = new StringBuilder();
            subscriber(app.port(), new WebSocket.Listener() {
                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                    text.append(data);
                    if (last) {
                        if (text.indexOf("\"tradeId\":" + received.get() + ",") >= 0) received.incrementAndGet();
                        text.setLength(0);
                    }
                    ws.request(1);
                    return null;
                }
            });
            assertTrue(subscribed.await(5, TimeUnit.SECONDS));

            long sent = 0;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (service.getActiveSessionCount() == 2 && System.nanoTime() < deadline) {
                for (int i = 0; i < 50; i++) service.broadcastTrade(trade(sent++));
                Thread.sleep(2);
            }

            assertEquals(1, service.getActiveSessionCount(), "The stalled client is disconnected");
            long total = sent;
            assertTrue(within(5, () -> received.get() == total), received.get() + " of " + total);
        } finally {
            app.stop();
        }
    }

    private static void subscriber(int port, WebSocket.Listener listener) throws Exception {
        HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/ws/feed"), listener).get(5, TimeUnit.SECONDS)
                .sendText("{\"action\":\"subscribe\",\"symbol\":\"AAPL\"}", true).get(5, TimeUnit.SECONDS);
    }

    private static boolean within(int seconds, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) return false;
            Thread.sleep(10);
        }
        return true;
    }
}
