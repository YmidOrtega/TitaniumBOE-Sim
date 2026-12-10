package com.boe.simulator.api.websocket;

import org.eclipse.jetty.websocket.api.Session;
import org.junit.jupiter.api.Test;

import io.javalin.http.servlet.JavalinWsServletContext;
import io.javalin.http.servlet.UpgradeRequestData;
import io.javalin.websocket.WsContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebSocketServiceCleanupTest {

    private static Session openSession() {
        Session session = mock(Session.class);
        when(session.isOpen()).thenReturn(true);
        return session;
    }

    // Javalin 7 builds a WsContext from the upgrade request, whose data carries the Jetty session
    private static WsContext context(String id, Session jetty) {
        UpgradeRequestData data = mock(UpgradeRequestData.class);
        when(data.getSession()).thenReturn(jetty);
        when(data.getSessionId()).thenReturn(id);
        JavalinWsServletContext upgrade = mock(JavalinWsServletContext.class);
        when(upgrade.getExtractedData()).thenReturn(data);
        return new WsContext(upgrade) {};
    }

    @Test
    void cleanup_closesAndRemovesIdleOpenSessions() throws Exception {
        WebSocketService service = new WebSocketService();
        Session jetty = openSession();
        service.addSession("idle", context("idle", jetty), null);
        Thread.sleep(20);

        assertEquals(1, service.cleanupInactiveSessions(10));

        verify(jetty).close(eq(1001), eq("Idle timeout"), any());
        assertEquals(0, service.getActiveSessionCount());
    }

    @Test
    void cleanup_keepsSessionsWithRecentActivity() throws Exception {
        WebSocketService service = new WebSocketService();
        Session jetty = openSession();
        service.addSession("live", context("live", jetty), null);
        Thread.sleep(20);
        service.recordActivity("live");

        assertEquals(0, service.cleanupInactiveSessions(10));

        verify(jetty, never()).close(anyInt(), anyString(), any());
        assertEquals(1, service.getActiveSessionCount());
    }

    @Test
    void cleanup_removesSessionsWhoseSocketIsAlreadyClosed() {
        WebSocketService service = new WebSocketService();
        Session jetty = mock(Session.class);
        when(jetty.isOpen()).thenReturn(false);
        service.addSession("gone", context("gone", jetty), null);

        assertEquals(1, service.cleanupInactiveSessions(60_000));

        verify(jetty, never()).close(anyInt(), anyString(), any());
        assertEquals(0, service.getActiveSessionCount());
    }
}
