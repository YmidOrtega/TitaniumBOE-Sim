package com.boe.simulator.api.controller;

import com.boe.simulator.api.dto.ApiResponse;
import com.boe.simulator.api.dto.TradeCorrection;
import com.boe.simulator.api.dto.TradeDTO;
import com.boe.simulator.api.service.TradeService;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.order.TradeDesk;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.function.LongFunction;

public class TradeController {
    private final TradeService tradeService;
    private final TradeDesk tradeDesk;

    public TradeController(TradeService tradeService, TradeDesk tradeDesk) {
        this.tradeService = tradeService;
        this.tradeDesk = tradeDesk;
    }

    public void bust(Context ctx) {
        amend(ctx, tradeDesk::bust);
    }

    public void correct(Context ctx) {
        amend(ctx, tradeId -> {
            TradeCorrection correction = ctx.bodyAsClass(TradeCorrection.class);
            return tradeDesk.correct(tradeId, correction.price(), correction.size());
        });
    }

    private void amend(Context ctx, LongFunction<Trade> action) {
        tradeDesk.authorize(ctx.attribute("username"));
        long tradeId = Long.parseLong(ctx.pathParam("tradeId"));
        try {
            ctx.json(ApiResponse.success(TradeDTO.fromTrade(action.apply(tradeId))));
        } catch (NoSuchElementException e) {
            ctx.status(HttpStatus.NOT_FOUND).json(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            ctx.status(HttpStatus.CONFLICT).json(ApiResponse.error(e.getMessage()));
        }
    }

    public void getRecentTrades(Context ctx) {
        int limit = ctx.queryParamAsClass("limit", Integer.class).getOrDefault(50);

        List<TradeDTO> trades = tradeService.getRecentTrades(limit);
        ctx.json(ApiResponse.success(trades));
    }

    public void getTradesBySymbol(Context ctx) {
        String symbol = ctx.pathParam("symbol");
        int limit = ctx.queryParamAsClass("limit", Integer.class).getOrDefault(50);

        List<TradeDTO> trades = tradeService.getTradesBySymbol(symbol, limit);
        ctx.json(ApiResponse.success(trades));
    }

    public void getUserTrades(Context ctx) {
        String username = ctx.attribute("username");
        int limit = ctx.queryParamAsClass("limit", Integer.class).getOrDefault(50);

        List<TradeDTO> trades = tradeService.getUserTrades(username, limit);
        ctx.json(ApiResponse.success(trades));
    }
}