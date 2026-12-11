package com.boe.simulator.server.order.request;

import java.util.List;

public interface MassCancelOrderRequest {
    default boolean hasMassCancelInst() { return true; }
    String getMassCancelInst();
    boolean hasClearingFirm();
    String getClearingFirm();
    String getRiskRoot();
    String getMassCancelId();
    default List<Integer> getCustomGroupIds() { return List.of(); }
    String getFieldError();
}
