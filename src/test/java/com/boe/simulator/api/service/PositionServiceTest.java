package com.boe.simulator.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.boe.simulator.api.dto.PositionDTO;
import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.matching.TradeRepository;

class PositionServiceTest {

    private static Trade bought(long id, String symbol, int qty, String price) {
        return new Trade(id, symbol, id, "B" + id, "me", 100 + id, "S" + id, "other",
                qty, new BigDecimal(price), Instant.parse("2026-12-11T15:00:00Z"), (byte) 1, "", Side.BUY);
    }

    @Test
    void positions_leaveOutBustedTrades_andUseCorrectedValues() {
        TradeRepository trades = mock(TradeRepository.class);
        when(trades.findByUsername("me")).thenReturn(List.of(
                bought(1, "SPX", 10, "2.00").corrected(new BigDecimal("1.00"), 4),
                bought(2, "SPX", 50, "9.00").busted(),
                bought(3, "DIS", 5, "1.00").busted()));
        PositionService positions = new PositionService(trades);

        List<PositionDTO> all = positions.getPositions("me");

        assertEquals(1, all.size());
        assertEquals(4, all.get(0).quantity());
        assertEquals(0, new BigDecimal("1.00").compareTo(all.get(0).avgPrice()));
        assertTrue(positions.getPosition("me", "DIS").isEmpty(), "A busted trade leaves no position");
        assertEquals(4, positions.getPosition("me", "SPX").orElseThrow().quantity());
    }
}
