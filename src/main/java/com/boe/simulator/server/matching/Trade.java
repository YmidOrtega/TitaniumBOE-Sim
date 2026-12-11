package com.boe.simulator.server.matching;

import com.boe.simulator.protocol.types.Side;

import java.math.BigDecimal;
import java.time.Instant;

public record Trade(
        long tradeId,
        String symbol,
        long buyOrderId,
        String buyClOrdID,
        String buyUsername,
        long sellOrderId,
        String sellClOrdID,
        String sellUsername,
        int quantity,
        BigDecimal price,
        Instant executionTime,
        byte matchingUnit,
        String clearingFirm,
        Side aggressorSide,
        Status status
) {
    /** What the Trade Desk has done to the trade since the match. */
    public enum Status { EXECUTED, CORRECTED, BUSTED }

    public Trade {
        if (symbol == null || symbol.isEmpty()) throw new IllegalArgumentException("Symbol is required");
        if (quantity <= 0) throw new IllegalArgumentException("Quantity must be positive");
        if (price == null || price.compareTo(BigDecimal.ZERO) <= 0) throw new IllegalArgumentException("Price must be positive");
        if (executionTime == null) executionTime = Instant.now();
        if (status == null) status = Status.EXECUTED;
    }

    public Trade(long tradeId, String symbol, long buyOrderId, String buyClOrdID, String buyUsername,
                 long sellOrderId, String sellClOrdID, String sellUsername, int quantity, BigDecimal price,
                 Instant executionTime, byte matchingUnit, String clearingFirm, Side aggressorSide) {
        this(tradeId, symbol, buyOrderId, buyClOrdID, buyUsername, sellOrderId, sellClOrdID, sellUsername,
                quantity, price, executionTime, matchingUnit, clearingFirm, aggressorSide, Status.EXECUTED);
    }

    public Trade corrected(BigDecimal correctedPrice, int correctedQuantity) {
        return new Trade(tradeId, symbol, buyOrderId, buyClOrdID, buyUsername, sellOrderId, sellClOrdID, sellUsername,
                correctedQuantity, correctedPrice, executionTime, matchingUnit, clearingFirm, aggressorSide, Status.CORRECTED);
    }

    /** Keeps the last price and size, which a Trade Cancel reports as LastPx and LastShares. */
    public Trade busted() {
        return new Trade(tradeId, symbol, buyOrderId, buyClOrdID, buyUsername, sellOrderId, sellClOrdID, sellUsername,
                quantity, price, executionTime, matchingUnit, clearingFirm, aggressorSide, Status.BUSTED);
    }

    public boolean isBusted() {
        return status == Status.BUSTED;
    }

    public BigDecimal getNotionalValue() {
        return price.multiply(BigDecimal.valueOf(quantity));
    }

    public boolean isSelfTrade() {
        return buyUsername.equals(sellUsername);
    }

    public long getTradeId() { return tradeId; }
    public String getSymbol() { return symbol; }
    public long getBuyOrderId() { return buyOrderId; }
    public String getBuyClOrdID() { return buyClOrdID; }
    public String getBuyUsername() { return buyUsername; }
    public long getSellOrderId() { return sellOrderId; }
    public String getSellClOrdID() { return sellClOrdID; }
    public String getSellUsername() { return sellUsername; }
    public int getQuantity() { return quantity; }
    public BigDecimal getPrice() { return price; }
    public Instant getExecutionTime() { return executionTime; }
    public byte getMatchingUnit() { return matchingUnit; }
    public String getClearingFirm() { return clearingFirm; }
    public Side getAggressorSide() { return aggressorSide; }
    public Status getStatus() { return status; }

    @Override
    public String toString() {
        return "Trade{id=%d, symbol='%s', qty=%d, price=%s, buy=%s, sell=%s}"
                .formatted(tradeId, symbol, quantity, price, buyClOrdID, sellClOrdID);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private long tradeId;
        private String symbol;
        private long buyOrderId;
        private String buyClOrdID;
        private String buyUsername;
        private long sellOrderId;
        private String sellClOrdID;
        private String sellUsername;
        private int quantity;
        private BigDecimal price;
        private Instant executionTime;
        private byte matchingUnit;
        private String clearingFirm;
        private Side aggressorSide;
        private Status status;

        public Builder tradeId(long tradeId) { this.tradeId = tradeId; return this; }
        public Builder symbol(String symbol) { this.symbol = symbol; return this; }
        public Builder buyOrderId(long buyOrderId) { this.buyOrderId = buyOrderId; return this; }
        public Builder buyClOrdID(String buyClOrdID) { this.buyClOrdID = buyClOrdID; return this; }
        public Builder buyUsername(String buyUsername) { this.buyUsername = buyUsername; return this; }
        public Builder sellOrderId(long sellOrderId) { this.sellOrderId = sellOrderId; return this; }
        public Builder sellClOrdID(String sellClOrdID) { this.sellClOrdID = sellClOrdID; return this; }
        public Builder sellUsername(String sellUsername) { this.sellUsername = sellUsername; return this; }
        public Builder quantity(int quantity) { this.quantity = quantity; return this; }
        public Builder price(BigDecimal price) { this.price = price; return this; }
        public Builder executionTime(Instant executionTime) { this.executionTime = executionTime; return this; }
        public Builder matchingUnit(byte matchingUnit) { this.matchingUnit = matchingUnit; return this; }
        public Builder clearingFirm(String clearingFirm) { this.clearingFirm = clearingFirm; return this; }
        public Builder aggressorSide(Side aggressorSide) { this.aggressorSide = aggressorSide; return this; }
        public Builder status(Status status) { this.status = status; return this; }

        public Trade build() {
            return new Trade(tradeId, symbol, buyOrderId, buyClOrdID, buyUsername,
                    sellOrderId, sellClOrdID, sellUsername, quantity, price,
                    executionTime, matchingUnit, clearingFirm, aggressorSide, status);
        }
    }
}
