package com.boe.simulator.server.order.request;

public interface CancelOrderRequest {
    String getOrigClOrdID();
    String getFieldError();

    default MassCancelOrderRequest asMassCancel() { return null; }
}
