package com.boe.simulator.api.websocket;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.OrdType;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.matching.OrderBook;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.Order;

import io.javalin.http.servlet.JavalinWsServletContext;
import io.javalin.http.servlet.UpgradeRequestData;
import io.javalin.websocket.WsContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Book updates are published off the matching path, folded while one is in flight, and only when watched. */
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

        verify(owner).sendText(contains("C1"), any());
        verify(subscriber, never()).sendText(anyString(), any());
        verify(other, never()).sendText(anyString(), any());
    }

    @Test
    void tradesAreNeverFolded() {
        Session jetty = watcher("w", "AAPL");

        service.broadcastTrade(trade(1));
        service.broadcastTrade(trade(2));

        verify(jetty, times(2)).sendText(anyString(), any());
    }

    @Test
    void aBookUpdateAfterStopIsDroppedWithoutThrowing() {
        watcher("w", "AAPL");
        service.stop();

        assertDoesNotThrow(() -> service.broadcastOrderBookUpdate("AAPL", new OrderBook("AAPL"), 10));
    }
}
