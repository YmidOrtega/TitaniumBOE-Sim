package com.boe.simulator.api.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class OrderRequestTest {

    @Test
    void buyLimit_mapsToAsciiWireValues() {
        OrderRequest request = new OrderRequest("DIS", "BUY", 10, new BigDecimal("100.00"), "LIMIT", null, null);
        assertEquals('1', request.getSideByte());
        assertEquals('2', request.getOrderTypeByte());
    }

    @Test
    void sellMarket_mapsToAsciiWireValues() {
        OrderRequest request = new OrderRequest("DIS", "SELL", 10, null, "MARKET", null, null);
        assertEquals('2', request.getSideByte());
        assertEquals('1', request.getOrderTypeByte());
    }
}
