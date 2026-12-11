package com.boe.simulator.api.middleware;

import java.util.logging.Level;
import java.util.logging.Logger;

import io.javalin.http.Context;
import io.javalin.http.Handler;
import io.javalin.http.HandlerType;

public class CorsFilter implements Handler {
    private static final Logger LOGGER = Logger.getLogger(CorsFilter.class.getName());
    private final String allowedOrigins;
    
    public CorsFilter() {
        this.allowedOrigins = System.getenv().getOrDefault(
            "ALLOWED_ORIGINS",
            "http://localhost:3000,http://localhost:4321,http://localhost:5173,http://localhost:8080"
        );
        
        if (allowedOrigins.contains("*")) LOGGER.warning("⚠️  CORS configured with wildcard (*) - NOT recommended for production");
        else LOGGER.log(Level.INFO, "CORS configured for origins: {0}", allowedOrigins);
    }
    
    @Override
    public void handle(Context ctx) {
        String origin = ctx.header("Origin");
        
        if (origin != null && isOriginAllowed(origin)) ctx.header("Access-Control-Allow-Origin", origin);
        else if (allowedOrigins.equals("*")) ctx.header("Access-Control-Allow-Origin", "*");
        else {
            if (origin == null) ctx.header("Access-Control-Allow-Origin", allowedOrigins.split(",")[0]);
        }
        
        ctx.header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        ctx.header("Access-Control-Allow-Headers", "Content-Type, Authorization");
        ctx.header("Access-Control-Allow-Credentials", "true");
        ctx.header("Access-Control-Max-Age", "3600");

        if (HandlerType.OPTIONS.equals(ctx.method())) {
            ctx.status(204);
            ctx.skipRemainingHandlers();
        }
    }
    
    private boolean isOriginAllowed(String origin) {
        if (allowedOrigins.equals("*")) return true;
        
        String[] allowed = allowedOrigins.split(",");
        for (String allowedOrigin : allowed) {
            if (allowedOrigin.trim().equalsIgnoreCase(origin)) return true;
        }
        return false;
    }
}