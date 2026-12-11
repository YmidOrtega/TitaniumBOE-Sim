package com.boe.simulator.server.order.request;

import java.math.BigDecimal;

public interface ModifyOrderRequest {
    String getClOrdID();
    String getOrigClOrdID();
    boolean hasOrderQty();
    int getOrderQty();
    boolean hasPrice();
    BigDecimal getPrice();
    byte getOrdType();
    boolean hasMaxFloor();
    int getMaxFloor();
    BigDecimal getStopPx();

    byte getCancelOrigOnReject();
    default boolean cancelsOrigOnReject() { return getCancelOrigOnReject() == 'Y'; }

    String getFieldError();
}
