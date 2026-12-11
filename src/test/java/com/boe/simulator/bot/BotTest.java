package com.boe.simulator.bot;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.boe.simulator.bot.strategy.RandomTraderStrategy;

@Timeout(10)
class BotTest {

    private static BotConfig config() {
        return new BotConfig("B1", "TEST", Set.of("DIS"), "BOT1", Duration.ofMillis(10), 1, 1, BigDecimal.ONE, true);
    }

    @Test
    void eachCycle_countsAnOrderPerSymbol_andAFailureWhenTheStrategyThrows() throws Exception {
        RandomTraderStrategy ok = mock(RandomTraderStrategy.class);
        Bot bot = new Bot(config(), ok);
        bot.start();
        while (bot.getStatistics().getSuccessfulOrders() == 0) Thread.sleep(5);
        bot.shutdown();
        assertFalse(bot.isRunning());
        verify(ok, atLeastOnce()).execute("DIS");

        RandomTraderStrategy failing = mock(RandomTraderStrategy.class);
        doThrow(new IllegalStateException("boom")).when(failing).execute(anyString());
        Bot broken = new Bot(config(), failing);
        broken.start();
        while (broken.getStatistics().getFailedOrders() == 0) Thread.sleep(5);
        broken.shutdown();
        assertEquals(0, broken.getStatistics().getSuccessfulOrders());
    }
}
