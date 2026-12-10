package com.boe.simulator.api.middleware;

import com.boe.simulator.api.dto.ApiResponse;
import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class ErrorHandlerTest {

    @Test
    void malformedBody_isABadRequest() throws Exception {
        JacksonException e = assertThrows(JacksonException.class, () -> new ObjectMapper().readTree("{bad"));
        Context ctx = mock(Context.class);

        ErrorHandler.handleMalformedBody().handle(e, ctx);

        verify(ctx).status(HttpStatus.BAD_REQUEST);
        verify(ctx).json(any(ApiResponse.class));
    }
}
