package com.boe.simulator.server.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.boe.simulator.protocol.types.Side;
import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.matching.TradeRepository;

class TradeDeskTest {
    private static final Trade TRADE = new Trade(7L, "SPX", 1L, "B1", "buyer", 2L, "S1", "seller",
            10, new BigDecimal("1.50"), Instant.parse("2026-12-11T15:00:00Z"), (byte) 1, "", Side.BUY);

    private TradeRepository trades;
    private OrderManager orderManager;
    private TradeDesk desk;

    @BeforeEach
    void setUp() {
        trades = mock(TradeRepository.class);
        orderManager = mock(OrderManager.class);
        desk = new TradeDesk(trades, orderManager, "DESK");
        when(trades.findById(7L)).thenReturn(Optional.of(TRADE));
        when(trades.findById(8L)).thenReturn(Optional.empty());
    }

    @Test
    void onlyTheConfiguredUser_mayActForTheDesk() {
        desk.authorize("DESK");
        assertEquals("Only the Trade Desk user may bust or correct trades",
                assertThrows(SecurityException.class, () -> desk.authorize("buyer")).getMessage());
        assertEquals("The Trade Desk is closed: set BOE_TRADE_DESK_USER to open it",
                assertThrows(SecurityException.class, () -> new TradeDesk(trades, orderManager, null).authorize("DESK")).getMessage());
    }

    @Test
    void bust_savesTheTradeAsBusted_andTellsBothSides() {
        Trade busted = desk.bust(7L);

        assertEquals(Trade.Status.BUSTED, busted.getStatus());
        assertEquals(10, busted.getQuantity(), "Keeps the last size for LastShares");
        verify(trades).save(busted);
        verify(orderManager).notifyTradeCancelledOrCorrected(TRADE, busted);
    }

    @Test
    void correct_keepsWhatIsNotGiven() {
        Trade price = desk.correct(7L, new BigDecimal("1.55"), null);
        Trade size = desk.correct(7L, null, 6);

        assertEquals(Trade.Status.CORRECTED, price.getStatus());
        assertEquals(10, price.getQuantity());
        assertEquals(new BigDecimal("1.55"), price.getPrice());
        assertEquals(6, size.getQuantity());
        assertEquals(new BigDecimal("1.50"), size.getPrice());
        verify(orderManager).notifyTradeCancelledOrCorrected(TRADE, price);
    }

    @Test
    void correct_rejectsValuesTheTradeCannotTake() {
        assertEquals("Corrected size must be 1 to 10",
                assertThrows(IllegalArgumentException.class, () -> desk.correct(7L, null, 11)).getMessage());
        assertThrows(IllegalArgumentException.class, () -> desk.correct(7L, null, 0));
        assertEquals("Corrected price must be positive",
                assertThrows(IllegalArgumentException.class, () -> desk.correct(7L, BigDecimal.ZERO, null)).getMessage());
        assertEquals("Nothing to correct: trade 7 is already 10 @ 1.5",
                assertThrows(IllegalArgumentException.class, () -> desk.correct(7L, new BigDecimal("1.5"), 10)).getMessage());
        verify(trades, never()).save(any());
    }

    @Test
    void aMissingOrBustedTrade_cannotBeAmended() {
        assertEquals("Trade 8 not found", assertThrows(NoSuchElementException.class, () -> desk.bust(8L)).getMessage());

        when(trades.findById(7L)).thenReturn(Optional.of(TRADE.busted()));
        assertEquals("Trade 7 is already busted", assertThrows(IllegalStateException.class, () -> desk.correct(7L, null, 5)).getMessage());
        verify(orderManager, never()).notifyTradeCancelledOrCorrected(any(), any());
    }

    @Test
    void aCorrectedTrade_canBeBustedLater_fromItsCorrectedValues() {
        Trade corrected = TRADE.corrected(new BigDecimal("1.55"), 6);
        when(trades.findById(7L)).thenReturn(Optional.of(corrected));

        Trade busted = desk.bust(7L);

        assertEquals(6, busted.getQuantity());
        verify(orderManager).notifyTradeCancelledOrCorrected(corrected, busted);
    }
}
