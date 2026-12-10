package com.boe.simulator.api.middleware;

import io.javalin.http.Context;
import io.javalin.http.HandlerType;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CorsFilterTest {

    private final Context ctx = mock(Context.class);

    @Test
    void preflight_isAnsweredBeforeTheAuthFilter() {
        when(ctx.method()).thenReturn(HandlerType.OPTIONS);
        when(ctx.header("Origin")).thenReturn("http://localhost:5173");

        new CorsFilter().handle(ctx);

        verify(ctx).header("Access-Control-Allow-Origin", "http://localhost:5173");
        verify(ctx).status(204);
        verify(ctx).skipRemainingHandlers();
    }

    @Test
    void regularRequest_continuesToTheNextHandler() {
        when(ctx.method()).thenReturn(HandlerType.POST);

        new CorsFilter().handle(ctx);

        verify(ctx, never()).skipRemainingHandlers();
    }
}
