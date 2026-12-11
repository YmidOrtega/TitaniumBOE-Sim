package com.boe.simulator.server.matching;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.persistence.RocksDBManager;

class TradeRepositoryServiceTest {
    private static final byte[] KEY = "trade:7".getBytes(StandardCharsets.UTF_8);
    private static final Trade TRADE = new Trade(7L, "SPX", 1L, "B1", "buyer", 2L, "S1", "seller",
            10, new BigDecimal("1.50"), Instant.parse("2026-12-11T15:00:00Z"), (byte) 1, "", Side.BUY);

    private final RocksDBManager db = mock(RocksDBManager.class);
    private final TradeRepositoryService repository = new TradeRepositoryService(db);

    @AfterEach
    void stop() {
        repository.stopAsyncPersistence();
    }

    private byte[] stored(Trade trade) throws Exception {
        repository.save(trade);
        ArgumentCaptor<byte[]> value = ArgumentCaptor.forClass(byte[].class);
        verify(db).put(eq(RocksDBManager.CF_TRADES), aryEq(KEY), value.capture());
        return value.getValue();
    }

    @Test
    void aCorrectionSurvivesTheRoundTrip() throws Exception {
        byte[] corrected = stored(TRADE.corrected(new BigDecimal("1.55"), 6));
        when(db.get(eq(RocksDBManager.CF_TRADES), aryEq(KEY))).thenReturn(corrected);

        Trade read = repository.findById(7L).orElseThrow();

        assertEquals(Trade.Status.CORRECTED, read.getStatus());
        assertEquals(6, read.getQuantity());
        assertEquals(new BigDecimal("1.55"), read.getPrice());
    }

    @Test
    void aTradeSavedBeforeTheStatusExisted_readsAsExecuted() throws Exception {
        String json = new String(stored(TRADE.busted()), StandardCharsets.UTF_8).replace(",\"status\":\"BUSTED\"", "");
        when(db.get(eq(RocksDBManager.CF_TRADES), aryEq(KEY))).thenReturn(json.getBytes(StandardCharsets.UTF_8));

        assertEquals(Trade.Status.EXECUTED, repository.findById(7L).orElseThrow().getStatus());
    }
}
