package com.boe.simulator.server.order.request;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

public interface NewOrderRequest {
    int getSequenceNumber();
    String getClOrdID();
    byte getSide();
    int getOrderQty();
    BigDecimal getPrice();
    String getSymbol();
    byte getCapacity();
    byte getRoutingInst();
    String getAccount();
    Instant getMaturityDate();
    BigDecimal getStrikePrice();
    byte getPutOrCall();
    byte getOpenClose();
    String getClearingFirm();
    byte getOrdType();
    byte getTimeInForce();
    int getMinQty();
    long getExpireTime();
    int getMaxFloor();
    int getDisplayRange();
    BigDecimal getStopPx();
    int getCustomGroupId();
    byte[] getPreventMatch();

    String getFieldError();

    default String getRiskReset() { return null; }

    default Map<String, byte[]> getEchoFields() { return Map.of(); }
}
