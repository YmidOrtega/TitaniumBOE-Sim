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

/** The responses of one BOE dialect to the requests of its own port; a failed write is the responder's to log, sequenced messages stay journaled. */
interface OrderEntryResponder {
    void acknowledged(Order order);
    void rejected(NewOrderRequest request, byte reason, String text);
    void modified(Order order, ModifyOrderRequest request);
    void modifyRejected(ModifyOrderRequest request, byte reason, String text);
    void cancelled(Order order, byte reason, byte subreason);
    /** Also the rejection of a mass cancel, whose request is a {@link CancelOrderRequest} with a mass cancel. */
    void cancelRejected(CancelOrderRequest request, byte reason, String text);
    /** A {@link PurgeOrdersRequest} for a purge. */
    void massCancelAcknowledged(MassCancelOrderRequest request, int count, int sourceMatchingUnit);
    void purgeRejected(PurgeOrdersRequest request, byte reason, String text);
    void purgeNotified(OrderManager.CancelResponse response, int count);
    void riskResetAcknowledged(ResetRiskRequest request, byte result);
    void sequenced(IntFunction<byte[]> event);
}
