package com.boe.simulator.server.connection;

import java.util.function.IntFunction;

import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.request.CancelOrderRequest;
import com.boe.simulator.server.order.request.MassCancelOrderRequest;
import com.boe.simulator.server.order.request.ModifyOrderRequest;
import com.boe.simulator.server.order.request.NewOrderRequest;
import com.boe.simulator.server.order.request.PurgeOrdersRequest;
import com.boe.simulator.server.order.request.ResetRiskRequest;

interface OrderEntryResponder {
    void acknowledged(Order order);
    void rejected(NewOrderRequest request, byte reason, String text);
    void modified(Order order, ModifyOrderRequest request);
    void modifyRejected(ModifyOrderRequest request, byte reason, String text);
    void cancelled(Order order, byte reason, byte subreason);
    void cancelRejected(CancelOrderRequest request, byte reason, String text);
    void massCancelAcknowledged(MassCancelOrderRequest request, int count, int sourceMatchingUnit);
    void purgeRejected(PurgeOrdersRequest request, byte reason, String text);
    void purgeNotified(OrderManager.CancelResponse response, int count);
    void riskResetAcknowledged(ResetRiskRequest request, byte result);
    void sequenced(IntFunction<byte[]> event);
}
