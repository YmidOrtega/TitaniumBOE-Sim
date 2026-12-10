package com.boe.simulator.api.middleware;

import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.api.dto.ApiResponse;
import com.fasterxml.jackson.core.JacksonException;

import io.javalin.config.RoutesConfig;
import io.javalin.http.ExceptionHandler;
import io.javalin.http.HttpStatus;

public class ErrorHandler {

    private ErrorHandler() {
    }
    private static final Logger LOGGER = Logger.getLogger(ErrorHandler.class.getName());

    public static ExceptionHandler<Exception> handle() {
        return (e, ctx) -> {
            LOGGER.log(Level.SEVERE, "Unhandled exception in REST API", e);

            ctx.status(HttpStatus.INTERNAL_SERVER_ERROR);
            ctx.json(ApiResponse.error("Internal server error: " + e.getMessage()));
        };
    }

    public static ExceptionHandler<IllegalArgumentException> handleIllegalArgument() {
        return (e, ctx) -> {
            LOGGER.log(Level.WARNING, "Bad request: {0}", e.getMessage());

            ctx.status(HttpStatus.BAD_REQUEST);
            ctx.json(ApiResponse.error(e.getMessage()));
        };
    }

    // A body that is not valid JSON, or does not fit the request type, is the client's mistake
    public static ExceptionHandler<JacksonException> handleMalformedBody() {
        return (e, ctx) -> {
            LOGGER.log(Level.FINE, "Malformed request body: {0}", e.getOriginalMessage());

            ctx.status(HttpStatus.BAD_REQUEST);
            ctx.json(ApiResponse.error("Malformed JSON body: " + e.getOriginalMessage()));
        };
    }

    public static ExceptionHandler<SecurityException> handleSecurity() {
        return (e, ctx) -> {
            LOGGER.log(Level.WARNING, "Security violation: {0}", e.getMessage());

            ctx.status(HttpStatus.FORBIDDEN);
            ctx.json(ApiResponse.error(e.getMessage()));
        };
    }

    public static void configure(RoutesConfig routes) {
        routes.exception(Exception.class, handle());
        routes.exception(IllegalArgumentException.class, handleIllegalArgument());
        routes.exception(SecurityException.class, handleSecurity());
        routes.exception(JacksonException.class, handleMalformedBody());
    }
}