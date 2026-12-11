package com.boe.simulator.bot;

import com.boe.simulator.bot.strategy.MarketMakerStrategy;
import com.boe.simulator.bot.strategy.RandomTraderStrategy;
import com.boe.simulator.bot.strategy.TrendFollowerStrategy;
import com.boe.simulator.server.matching.MatchingEngine;
import com.boe.simulator.server.matching.TradeRepository;
import com.boe.simulator.server.order.OrderManager;

import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

public class MarketSimulator {
    private static final Logger LOGGER = Logger.getLogger(MarketSimulator.class.getName());

    private final OrderManager orderManager;
    private final MatchingEngine matchingEngine;
    private final TradeRepository tradeRepository;
    private final BotManager botManager;
    private final ScheduledExecutorService statusScheduler;

    private volatile boolean running;

    public MarketSimulator(
            OrderManager orderManager,
            MatchingEngine matchingEngine,
            TradeRepository tradeRepository
    ) {
        this.orderManager = orderManager;
        this.matchingEngine = matchingEngine;
        this.tradeRepository = tradeRepository;
        this.botManager = new BotManager();
        this.statusScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r);
            t.setName("MarketSimulator-Status");
            t.setDaemon(true);
            return t;
        });
        this.running = false;
    }

    public void initializeDefaultBots() {
        Set<String> primarySymbols = Set.of("AAPL", "MSFT", "GOOGL");
        Set<String> allSymbols = Set.of("AAPL", "MSFT", "GOOGL", "AMZN", "META");

        BotConfig mmConfig = BotConfig.marketMaker(
                "MM-001",
                primarySymbols,
                "MARKET_MAKER"
        );
        MarketMakerStrategy mmStrategy = new MarketMakerStrategy(mmConfig);
        mmStrategy.initialize(orderManager, matchingEngine);
        botManager.registerBot(mmConfig, mmStrategy);

        BotConfig rtConfig = BotConfig.randomTrader(
                "TRADER-001",
                allSymbols,
                "BOT_TRADER"
        );
        RandomTraderStrategy rtStrategy = new RandomTraderStrategy(rtConfig);
        rtStrategy.initialize(orderManager, matchingEngine);
        botManager.registerBot(rtConfig, rtStrategy);

        BotConfig tfConfig = BotConfig.trendFollower(
                "TREND-001",
                primarySymbols,
                "BOT_TREND"
        );
        TrendFollowerStrategy tfStrategy = new TrendFollowerStrategy(tfConfig, tradeRepository);
        tfStrategy.initialize(orderManager, matchingEngine);
        botManager.registerBot(tfConfig, tfStrategy);

        LOGGER.info("Default bots initialized");
    }

    public void start() {
        if (running) {
            LOGGER.warning("MarketSimulator is already running");
            return;
        }

        running = true;

        botManager.startAll();

        statusScheduler.scheduleAtFixedRate(
                this::printStatus,
                30,
                30,
                TimeUnit.SECONDS
        );

        LOGGER.info("✓ MarketSimulator started");
    }

    public void stop() {
        if (!running) return;

        running = false;

        botManager.stopAll();

        statusScheduler.shutdown();

        LOGGER.info("✓ MarketSimulator stopped");
    }

    public void shutdown() {
        stop();

        botManager.shutdown();

        try {
            if (!statusScheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                statusScheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            statusScheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }

        LOGGER.info("✓ MarketSimulator shutdown complete");
    }

    public boolean removeBot(String botId) {
        return botManager.removeBot(botId);
    }

    public BotManager getBotManager() {
        return botManager;
    }

    public void printStatus() {
        botManager.printStatus();
    }

    public SimulatorStatistics getStatistics() {
        var aggStats = botManager.getAggregatedStatistics();

        return new SimulatorStatistics(
                running,
                aggStats.totalBots(),
                aggStats.runningBots(),
                aggStats.totalOrders(),
                aggStats.successfulOrders(),
                aggStats.failedOrders(),
                aggStats.totalVolume(),
                matchingEngine.getTotalMatches()
        );
    }

    public boolean isRunning() {
        return running;
    }

    public record SimulatorStatistics(
            boolean running,
            int totalBots,
            int runningBots,
            long totalOrders,
            long successfulOrders,
            long failedOrders,
            long totalVolume,
            long totalMatches
    ) {}
}