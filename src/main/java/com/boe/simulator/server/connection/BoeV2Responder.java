package com.boe.simulator.server.connection;

import java.io.IOException;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.protocol.message.CancelOrderMessage;
import com.boe.simulator.protocol.message.CancelRejectedMessage;
import com.boe.simulator.protocol.message.MassCancelAcknowledgmentMessage;
import com.boe.simulator.protocol.message.ModifyOrderMessage;
import com.boe.simulator.protocol.message.NewOrderMessage;
import com.boe.simulator.protocol.message.OrderAcknowledgmentMessage;
import com.boe.simulator.protocol.message.OrderCancelledMessage;
import com.boe.simulator.protocol.message.OrderModifiedMessage;
import com.boe.simulator.protocol.message.OrderRejectedMessage;
import com.boe.simulator.protocol.message.OrderReturnFields;
import com.boe.simulator.protocol.message.PurgeNotificationMessage;
import com.boe.simulator.protocol.message.PurgeRejectedMessage;
import com.boe.simulator.protocol.message.ReturnField;
import com.boe.simulator.protocol.message.ReturnFields;
import com.boe.simulator.protocol.message.RiskResetAcknowledgmentMessage;
import com.boe.simulator.protocol.message.UserModifyRejectedMessage;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.request.CancelOrderRequest;
import com.boe.simulator.server.order.request.MassCancelOrderRequest;
import com.boe.simulator.server.order.request.ModifyOrderRequest;
import com.boe.simulator.server.order.request.NewOrderRequest;
import com.boe.simulator.server.order.request.PurgeOrdersRequest;
import com.boe.simulator.server.order.request.ResetRiskRequest;
import com.boe.simulator.server.session.BoeConnection;
import com.boe.simulator.server.session.BoeSessionState;
import com.boe.simulator.server.session.ClientSession;

/** BOEv2 responses, with the return fields the session asked for at login. */
final class BoeV2Responder implements OrderEntryResponder {
    private static final Logger LOGGER = Logger.getLogger(BoeV2Responder.class.getName());

    @FunctionalInterface
    private interface Send {
        void run() throws IOException;
    }

    private final BoeConnection connection;
    private final ClientSession session;

    BoeV2Responder(BoeConnection connection) {
        this.connection = connection;
        this.session = connection.getSession();
    }

    private void send(String what, Object detail, Send send) {
        try {
            send.run();
            LOGGER.log(Level.FINE, "[Session {0}] → Sent {1}: {2}", new Object[]{session.getConnectionId(), what, detail});
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + session.getConnectionId() + "] Error sending " + what
                    + " (sequenced messages stay journaled for replay)");
        }
    }

    @Override
    public void acknowledged(Order order) {
        send("OrderAcknowledgment", order.getClOrdID(), () -> connection.sendSequenced(seq -> OrderAcknowledgmentMessage.fromOrder(
                order, BoeSessionState.MATCHING_UNIT, seq, session.getReturnBitfields()).toBytes()));
    }

    @Override
    public void rejected(NewOrderRequest request, byte reason, String text) {
        ReturnFields values = OrderReturnFields.forNewOrder((NewOrderMessage) request);
        send("OrderRejected", request.getClOrdID(), () -> connection.sendMessage(new OrderRejectedMessage(request.getClOrdID(), reason, text)
                .withReturnFields(values.select(session.getReturnBitfields(), OrderRejectedMessage.MESSAGE_TYPE)).toBytes()));
    }

    @Override
    public void modified(Order order, ModifyOrderRequest request) {
        send("OrderModified", order.getClOrdID(), () -> connection.sendSequenced(seq -> OrderModifiedMessage.fromOrder(
                order, BoeSessionState.MATCHING_UNIT, seq, session.getReturnBitfields(), request.getOrigClOrdID()).toBytes()));
    }

    @Override
    public void modifyRejected(ModifyOrderRequest request, byte reason, String text) {
        ReturnFields values = new ReturnFields().put(ReturnField.ROUTING_FIRM_ID, ((ModifyOrderMessage) request).getRoutingFirmID());
        send("UserModifyRejected", request.getClOrdID(), () -> connection.sendMessage(new UserModifyRejectedMessage(request.getClOrdID(), reason, text)
                .withReturnFields(values.select(session.getReturnBitfields(), UserModifyRejectedMessage.MESSAGE_TYPE)).toBytes()));
    }

    @Override
    public void cancelled(Order order, byte reason, byte subreason) {
        OrderCancelledMessage cancelled = OrderCancelledMessage.fromOrder(order, reason, OrderReturnFields.forOrder(order)
                .put(ReturnField.SUBREASON, subreason != 0 ? subreason : null)
                .select(session.getReturnBitfields(), OrderCancelledMessage.MESSAGE_TYPE));
        cancelled.setMatchingUnit(BoeSessionState.MATCHING_UNIT);
        send("OrderCancelled", order.getClOrdID(), () -> connection.sendSequenced(seq -> {
            cancelled.setSequenceNumber(seq);
            return cancelled.toBytes();
        }));
    }

    @Override
    public void cancelRejected(CancelOrderRequest request, byte reason, String text) {
        CancelOrderMessage m = (CancelOrderMessage) request;
        ReturnFields values = new ReturnFields()
                .put(ReturnField.MASS_CANCEL_ID, m.getMassCancelId())
                .put(ReturnField.ROUTING_FIRM_ID, m.getRoutingFirmID());
        send("CancelRejected", request.getOrigClOrdID(), () -> connection.sendMessage(new CancelRejectedMessage(request.getOrigClOrdID(), reason, text)
                .withReturnFields(values.select(session.getReturnBitfields(), CancelRejectedMessage.MESSAGE_TYPE)).toBytes()));
    }

    @Override
    public void massCancelAcknowledged(MassCancelOrderRequest request, int count, int sourceMatchingUnit) {
        send("MassCancelAcknowledgment", request.getMassCancelId(), () -> connection.sendMessage(
                new MassCancelAcknowledgmentMessage(request.getMassCancelId(), count, sourceMatchingUnit).toBytes()));
    }

    @Override
    public void purgeRejected(PurgeOrdersRequest request, byte reason, String text) {
        send("PurgeRejected", text, () -> connection.sendMessage(new PurgeRejectedMessage(reason, text).withReturnFields(new ReturnFields()
                .put(ReturnField.MASS_CANCEL_ID, request.getMassCancelId())
                .select(session.getReturnBitfields(), PurgeRejectedMessage.MESSAGE_TYPE)).toBytes()));
    }

    @Override
    public void purgeNotified(OrderManager.CancelResponse response, int count) {
        send("PurgeNotification", response.getMassCancelId(), () -> connection.sendMessage(new PurgeNotificationMessage(
                response.getMassCancelId(), count, BoeSessionState.MATCHING_UNIT,
                response.getPurgeClearingFirm(), response.getPurgeRiskRoot(), response.isLockout()).toBytes()));
    }

    @Override
    public void riskResetAcknowledged(ResetRiskRequest request, byte result) {
        String id = request.getRiskStatusID();
        send("RiskResetAcknowledgment", id, () -> connection.sendMessage(new RiskResetAcknowledgmentMessage(id, result).toBytes()));
    }

    @Override
    public void sequenced(IntFunction<byte[]> event) {
        send("execution", "", () -> connection.sendSequenced(event));
    }
}
