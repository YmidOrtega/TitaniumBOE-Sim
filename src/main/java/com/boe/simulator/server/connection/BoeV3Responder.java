package com.boe.simulator.server.connection;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;

import java.io.IOException;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.protocol.v3.V3Field;
import com.boe.simulator.protocol.v3.V3Message;
import com.boe.simulator.protocol.v3.V3Orders;
import com.boe.simulator.protocol.v3.V3Requests;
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

/** BOEv3 responses (pp.62-88): fixed layouts, InFlight and RequestReceivedTime on each. */
final class BoeV3Responder implements OrderEntryResponder {
    private static final Logger LOGGER = Logger.getLogger(BoeV3Responder.class.getName());
    private static final int TEXT_LENGTH = ORDER_REJECTED.lengthOf(TEXT);

    @FunctionalInterface
    private interface Send {
        void run() throws IOException;
    }

    private final BoeConnection connection;
    private final V3Orders orders;
    private final LongSupplier receivedAt;

    BoeV3Responder(BoeConnection connection, V3Orders orders, LongSupplier receivedAt) {
        this.connection = connection;
        this.orders = orders;
        this.receivedAt = receivedAt;
    }

    private void send(String what, Send send) {
        try {
            send.run();
        } catch (IOException e) {
            LOGGER.log(Level.SEVERE, e, () -> "[Session " + connection.getSession().getConnectionId() + "] Error sending " + what
                    + " (sequenced messages stay journaled for replay)");
        }
    }

    private void unsequenced(V3Message message) {
        send(message.layout().name(), () -> connection.sendMessage(message.toBytes()));
    }

    private void sequencedMessage(String what, IntFunction<byte[]> message) {
        send(what, () -> connection.sendSequenced(message));
    }

    @Override
    public void acknowledged(Order order) {
        sequencedMessage("OrderAcknowledgement", orders.acknowledged(order, receivedAt.getAsLong()));
    }

    @Override
    public void rejected(NewOrderRequest request, byte reason, String text) {
        unsequenced(echo(orders.response(ORDER_REJECTED), request)
                .text(CL_ORD_ID, request.getClOrdID())
                .character(ORDER_REJECT_REASON, reason)
                .text(TEXT, fit(text)));
    }

    @Override
    public void modified(Order order, ModifyOrderRequest request) {
        sequencedMessage("OrderModified", orders.modified(order, request.getOrigClOrdID(), receivedAt.getAsLong()));
    }

    @Override
    public void modifyRejected(ModifyOrderRequest request, byte reason, String text) {
        unsequenced(echo(orders.response(MODIFY_REJECTED), request)
                .text(CL_ORD_ID, request.getClOrdID())
                .text(ORIG_CL_ORD_ID, request.getOrigClOrdID())
                .character(MODIFY_REJECT_REASON, reason)
                .text(TEXT, fit(text)));
    }

    @Override
    public void cancelled(Order order, byte reason, byte subreason) {
        sequencedMessage("OrderCancelled", orders.cancelled(order, reason, subreason, receivedAt.getAsLong()));
    }

    @Override
    public void cancelRejected(CancelOrderRequest request, byte reason, String text) {
        MassCancelOrderRequest mass = request.asMassCancel();
        if (mass != null) {
            unsequenced(orders.response(MASS_CANCEL_REJECTED)
                    .text(MASS_CANCEL_ID, mass.getMassCancelId())
                    .character(MASS_CANCEL_REJECT_REASON, reason)
                    .text(TEXT, fit(text)));
            return;
        }
        unsequenced(echo(orders.response(CANCEL_REJECTED), request)
                .text(CL_ORD_ID, request.getOrigClOrdID())
                .character(CANCEL_REJECT_REASON, reason)
                .text(TEXT, fit(text)));
    }

    @Override
    public void massCancelAcknowledged(MassCancelOrderRequest request, int count, int sourceMatchingUnit) {
        boolean purge = request instanceof PurgeOrdersRequest;
        V3Message ack = orders.response(purge ? PURGE_ACKNOWLEDGEMENT : MASS_CANCEL_ACKNOWLEDGEMENT)
                .text(MASS_CANCEL_ID, request.getMassCancelId())
                .binary(CANCELLED_ORDER_COUNT, count)
                .binary(REQUEST_RECEIVED_TIME, receivedAt.getAsLong());
        if (purge) ack.binary(SOURCE_MATCHING_UNIT, sourceMatchingUnit);
        unsequenced(ack);
    }

    @Override
    public void purgeRejected(PurgeOrdersRequest request, byte reason, String text) {
        unsequenced(orders.response(PURGE_REJECTED)
                .text(MASS_CANCEL_ID, request.getMassCancelId())
                .character(PURGE_REJECT_REASON, reason)
                .text(TEXT, fit(text)));
    }

    @Override
    public void purgeNotified(OrderManager.CancelResponse response, int count) {
        V3Message notification = orders.response(PURGE_NOTIFICATION)
                .text(MASS_CANCEL_ID, response.getMassCancelId())
                .binary(CANCELLED_ORDER_COUNT, count)
                .binary(SOURCE_MATCHING_UNIT, BoeSessionState.MATCHING_UNIT)
                .character(MASS_CANCEL_LOCKOUT, (byte) (response.isLockout() ? 'Y' : 'N'));
        if (response.getPurgeClearingFirm() != null) notification.text(CLEARING_FIRM, response.getPurgeClearingFirm());
        if (response.getPurgeRiskRoot() != null) notification.text(RISK_ROOT, response.getPurgeRiskRoot());
        unsequenced(notification);
    }

    @Override
    public void riskResetAcknowledged(ResetRiskRequest request, byte result) {
        unsequenced(orders.response(RESET_RISK_ACKNOWLEDGEMENT)
                .text(RISK_STATUS_ID, request.getRiskStatusID())
                .character(RISK_RESET_RESULT, result)
                .binary(REQUEST_RECEIVED_TIME, receivedAt.getAsLong()));
    }

    @Override
    public void sequenced(IntFunction<byte[]> event) {
        sequencedMessage("execution", event);
    }

    void quoteUpdateRejected(String quoteUpdateId, byte reason) {
        unsequenced(orders.response(QUOTE_UPDATE_REJECTED)
                .text(QUOTE_UPDATE_ID, quoteUpdateId)
                .character(QUOTE_REJECT_REASON, reason));
    }

    // ClearingFirm and RoutingFirmID come back as the member sent them
    private static V3Message echo(V3Message response, Object request) {
        if (request instanceof V3Requests.FromV3 v3) {
            copy(v3.message(), response, CLEARING_FIRM);
            copy(v3.message(), response, ROUTING_FIRM_ID);
        }
        return response;
    }

    private static void copy(V3Message from, V3Message to, V3Field field) {
        if (from.layout().has(field) && to.layout().has(field)) to.text(field, from.text(field));
    }

    private static String fit(String text) {
        if (text == null) return "";
        String printable = text.replaceAll("[^\\x20-\\x7E]", "?");
        return printable.length() <= TEXT_LENGTH ? printable : printable.substring(0, TEXT_LENGTH);
    }
}
