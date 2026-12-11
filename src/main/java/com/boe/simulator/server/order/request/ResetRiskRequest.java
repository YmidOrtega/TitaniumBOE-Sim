package com.boe.simulator.server.order.request;

public interface ResetRiskRequest {
    String getRiskReset();
    int getTargetMatchingUnit();
    String getClearingFirm();
    String getRiskRoot();
    int getCustomGroupId();
    String getFieldError();
}
