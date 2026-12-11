package com.boe.simulator.server.order.request;

public interface PurgeOrdersRequest extends MassCancelOrderRequest {
    boolean hasMatchingUnitField();
    int getTargetMatchingUnit();
}
