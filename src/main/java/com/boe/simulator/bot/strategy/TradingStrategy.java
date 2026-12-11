package com.boe.simulator.bot.strategy;

import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.order.OrderManager;

public sealed interface TradingStrategy permits MarketMakerStrategy, RandomTraderStrategy, TrendFollowerStrategy {
    void execute(String symbol);

    void initialize(OrderManager orderManager, MatchingEngine matchingEngine);

    default void cleanup() {
        // Default: no cleanup needed
    }

    String getStrategyName();
}