package com.boe.simulator.server.order;

import java.math.BigDecimal;
import java.util.NoSuchElementException;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.server.matching.Trade;
import com.boe.simulator.server.matching.TradeRepository;

/** The simulator's Cboe Trade Desk: busts and corrects trades, then tells both sides over BOE. */
public final class TradeDesk {
    private static final Logger LOGGER = Logger.getLogger(TradeDesk.class.getName());

    private final TradeRepository trades;
    private final OrderManager orderManager;
    private final String user;

    /** A null user keeps the desk closed. */
    public TradeDesk(TradeRepository trades, OrderManager orderManager, String user) {
        this.trades = trades;
        this.orderManager = orderManager;
        this.user = user;
    }

    public void authorize(String username) {
        if (user == null) throw new SecurityException("The Trade Desk is closed: set BOE_TRADE_DESK_USER to open it");
        if (!user.equals(username)) throw new SecurityException("Only the Trade Desk user may bust or correct trades");
    }

    public synchronized Trade bust(long tradeId) {
        Trade before = liveTrade(tradeId);
        return amend(before, before.busted());
    }

    /** A null price or size keeps the current one. */
    public synchronized Trade correct(long tradeId, BigDecimal price, Integer size) {
        Trade before = liveTrade(tradeId);
        BigDecimal correctedPrice = price != null ? price : before.getPrice();
        int correctedSize = size != null ? size : before.getQuantity();
        if (correctedPrice.signum() <= 0) throw new IllegalArgumentException("Corrected price must be positive");
        if (correctedSize < 1 || correctedSize > before.getQuantity()) {
            throw new IllegalArgumentException("Corrected size must be 1 to " + before.getQuantity());
        }
        if (correctedPrice.compareTo(before.getPrice()) == 0 && correctedSize == before.getQuantity()) {
            throw new IllegalArgumentException("Nothing to correct: trade " + tradeId + " is already "
                    + correctedSize + " @ " + correctedPrice.toPlainString());
        }
        return amend(before, before.corrected(correctedPrice, correctedSize));
    }

    private Trade liveTrade(long tradeId) {
        Trade trade = trades.findById(tradeId).orElseThrow(() -> new NoSuchElementException("Trade " + tradeId + " not found"));
        if (trade.isBusted()) throw new IllegalStateException("Trade " + tradeId + " is already busted");
        return trade;
    }

    private Trade amend(Trade before, Trade after) {
        trades.save(after);
        orderManager.notifyTradeCancelledOrCorrected(before, after);
        String was = before.getQuantity() + " @ " + before.getPrice().toPlainString();
        LOGGER.log(Level.INFO, after.isBusted()
                ? "Trade Desk busted trade " + after.getTradeId() + " (" + was + ")"
                : "Trade Desk corrected trade " + after.getTradeId() + ": " + was + " -> " + after.getQuantity() + " @ " + after.getPrice().toPlainString());
        return after;
    }
}
