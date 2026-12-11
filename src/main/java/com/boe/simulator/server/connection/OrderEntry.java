package com.boe.simulator.server.connection;

import java.time.Duration;
import java.util.List;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.boe.simulator.protocol.types.OrderReason;
import com.boe.simulator.protocol.types.RiskResetResult;
import com.boe.simulator.server.order.Order;
import com.boe.simulator.server.order.OrderManager;
import com.boe.simulator.server.order.OrderState;
import com.boe.simulator.server.order.request.CancelOrderRequest;
import com.boe.simulator.server.order.request.MassCancelOrderRequest;
import com.boe.simulator.server.order.request.ModifyOrderRequest;
import com.boe.simulator.server.order.request.NewOrderRequest;
import com.boe.simulator.server.order.request.PurgeOrdersRequest;
import com.boe.simulator.server.order.request.ResetRiskRequest;
import com.boe.simulator.server.ratelimit.IdenticalRequestLimiter;
import com.boe.simulator.server.ratelimit.OrderRateThreshold;
import com.boe.simulator.server.session.ClientSession;

/** The application flow of a BOE port, whatever dialect it speaks: checks, the order manager, then the responses in order. */
final class OrderEntry {
    private static final Logger LOGGER = Logger.getLogger(OrderEntry.class.getName());

    private final OrderManager orderManager;
    private final ClientSession session;
    private final OrderEntryResponder respond;
    private final OrderRateThreshold orderRateThreshold;
    private final IdenticalRequestLimiter identicalMassCancels = new IdenticalRequestLimiter(10, Duration.ofSeconds(1));
    private final IdenticalRequestLimiter identicalPurges = new IdenticalRequestLimiter(10, Duration.ofSeconds(1));
    private final IdenticalRequestLimiter riskResets = new IdenticalRequestLimiter(1, Duration.ofMillis(100));

    private record SingleCancel(String getOrigClOrdID) implements CancelOrderRequest {
        @Override public String getFieldError() { return null; }
        @Override public MassCancelOrderRequest asMassCancel() { return null; }
    }

    OrderEntry(OrderManager orderManager, ClientSession session, OrderEntryResponder respond, OrderRateThreshold orderRateThreshold) {
        this.orderManager = orderManager;
        this.session = session;
        this.respond = respond;
        this.orderRateThreshold = orderRateThreshold;
    }

    void submit(Object request, int matchingUnit, boolean receivedDuringReplay) {
        if (matchingUnit != 0) {
            LOGGER.log(Level.WARNING, "[Session {0}] {1} with MatchingUnit {2} rejected",
                    new Object[]{session.getConnectionId(), request.getClass().getSimpleName(), matchingUnit});
            rejectAll(request, OrderReason.UNFORESEEN, "MatchingUnit must be 0 for inbound messages", RiskResetResult.INVALID_MATCHING_UNIT, true);
            return;
        }
        if (receivedDuringReplay && !(request instanceof CancelOrderRequest) && !(request instanceof PurgeOrdersRequest)) {
            rejectAll(request, OrderReason.RECEIVED_DURING_REPLAY, "Order received by Cboe during replay", RiskResetResult.IN_REPLAY, false);
            return;
        }
        if (overOrderRateThreshold(request)) return;

        switch (request) {
            case NewOrderRequest m -> newOrder(m);
            case CancelOrderRequest m -> cancel(m);
            case ModifyOrderRequest m -> modify(m);
            case PurgeOrdersRequest m -> purge(m);
            case ResetRiskRequest m -> resetRisk(m);
            default -> LOGGER.log(Level.WARNING, "[Session {0}] Unsupported inbound application message: {1}",
                    new Object[]{session.getConnectionId(), request.getClass().getSimpleName()});
        }
    }

    private void rejectAll(Object request, byte reason, String text, byte riskResult, boolean cancelsAndPurges) {
        switch (request) {
            case NewOrderRequest m -> respond.rejected(m, reason, text);
            case ModifyOrderRequest m -> respond.modifyRejected(m, reason, text);
            case CancelOrderRequest m when cancelsAndPurges -> respond.cancelRejected(m, reason, text);
            case PurgeOrdersRequest m when cancelsAndPurges -> respond.purgeRejected(m, reason, text);
            case ResetRiskRequest m -> respond.riskResetAcknowledged(m, riskResult);
            default -> LOGGER.log(Level.WARNING, "[Session {0}] Ignoring {1}: {2}",
                    new Object[]{session.getConnectionId(), request.getClass().getSimpleName(), text});
        }
    }

    // Above the Port / Symbol Order Rate Threshold new orders are rejected, modifies become cancels and cancels go through (p.221)
    private boolean overOrderRateThreshold(Object request) {
        String symbol = switch (request) {
            case NewOrderRequest m -> m.getSymbol();
            case ModifyOrderRequest m -> orderManager.findByClOrdID(m.getOrigClOrdID()).map(Order::getSymbol).orElse(null);
            default -> null;
        };
        if (!orderRateThreshold.exceeded(symbol)) return false;
        switch (request) {
            case NewOrderRequest m -> respond.rejected(m, OrderReason.RATE_THRESHOLD, "Order rate threshold exceeded");
            case ModifyOrderRequest m -> {
                OrderManager.CancelResponse cancel = orderManager.processCancelOrder(new SingleCancel(m.getOrigClOrdID()), session);
                if (cancel.isCancelled()) respond.cancelled(cancel.getOrder(), cancel.getCancelReason(), (byte) 0);
                else respond.modifyRejected(m, OrderReason.RATE_THRESHOLD, "Order rate threshold exceeded");
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void newOrder(NewOrderRequest request) {
        OrderManager.OrderResponse response = orderManager.processNewOrder(request, session);
        if (!response.isAcknowledged()) {
            respond.rejected(request, response.getRejectReason(), response.getRejectText());
            return;
        }
        respond.acknowledged(response.getOrder());
        sequenced(response.getExecutions());
        if (response.getOrder().getState() == OrderState.CANCELLED) {
            respond.cancelled(response.getOrder(), cancelReasonOf(response.getOrder(), OrderReason.NO_LIQUIDITY), (byte) 0);
        }
    }

    private void modify(ModifyOrderRequest request) {
        OrderManager.ModifyResponse response = orderManager.processModifyOrder(request, session);
        if (response.isModified()) {
            respond.modified(response.getOrder(), request);
            sequenced(response.getExecutions());
        } else if (response.isAutoCancelled()) {
            sequenced(response.getExecutions());
            respond.cancelled(response.getOrder(), cancelReasonOf(response.getOrder(), OrderReason.USER_REQUESTED), (byte) 0);
        } else {
            respond.modifyRejected(request, response.getRejectReason(), response.getRejectText());
            if (response.cancelledOriginal()) respond.cancelled(response.getOrder(), OrderReason.USER_REQUESTED, (byte) 0);
        }
    }

    private void cancel(CancelOrderRequest request) {
        MassCancelOrderRequest mass = request.asMassCancel();
        if (mass != null && request.getFieldError() == null && !identicalMassCancels.tryAcquire(identicalMassCancelKey(mass))) {
            respond.cancelRejected(request, OrderReason.RATE_THRESHOLD, "More than 10 identical mass cancels per second");
            return;
        }
        OrderManager.CancelResponse response = orderManager.processCancelOrder(request, session);
        if (response.isCancelled()) {
            respond.cancelled(response.getOrder(), response.getCancelReason(), (byte) 0);
        } else if (response.isMassCancelled()) {
            char style = response.getAckStyle();
            if (style == 'M' || style == 'B') cancelledEach(response);
            if (style == 'S' || style == 'B') respond.massCancelAcknowledged(response.getMassCancelId(), response.getMassCancelCount(), 0);
        } else {
            respond.cancelRejected(request, response.getRejectReason(), response.getRejectText());
        }
    }

    private void purge(PurgeOrdersRequest request) {
        if (request.getFieldError() == null && !identicalPurges.tryAcquire(identicalPurgeKey(request))) {
            respond.purgeRejected(request, OrderReason.RATE_THRESHOLD, "More than 10 identical purges per second");
            return;
        }
        OrderManager.CancelResponse response = orderManager.processPurgeOrders(request, session);
        if (response.isRejected()) {
            respond.purgeRejected(request, response.getRejectReason(), response.getRejectText());
            return;
        }
        int count = response.getMassCancelCount();
        String id = response.getMassCancelId();
        switch (response.getAckStyle()) {
            case 'M' -> cancelledEach(response);
            case 'S' -> respond.massCancelAcknowledged(id, count, 0);
            case 'B' -> {
                cancelledEach(response);
                respond.massCancelAcknowledged(id, count, 0);
            }
            case 'A' -> {
                respond.massCancelAcknowledged(id, count, 0);
                if (count > 0) respond.purgeNotified(response, count);
            }
            case 'I' -> {
                if (count > 0) respond.massCancelAcknowledged(id, count, com.boe.simulator.server.session.BoeSessionState.MATCHING_UNIT);
                respond.massCancelAcknowledged(id, count, 0);
            }
            default -> LOGGER.log(Level.WARNING, "Unexpected acknowledgement style {0}", response.getAckStyle());
        }
    }

    private void resetRisk(ResetRiskRequest request) {
        boolean allowed = riskResets.tryAcquireAll(request.getRiskReset().chars().mapToObj(type -> riskResetKey((char) type, request)).toList());
        byte result = allowed ? orderManager.processResetRisk(request, session.getUsername()) : RiskResetResult.IGNORED;
        respond.riskResetAcknowledged(request, result);
    }

    private void cancelledEach(OrderManager.CancelResponse response) {
        for (Order order : response.getMassCancelledOrders()) respond.cancelled(order, response.getCancelReason(), response.getSubreason());
    }

    private void sequenced(List<IntFunction<byte[]>> events) {
        for (IntFunction<byte[]> event : events) respond.sequenced(event);
    }

    private static byte cancelReasonOf(Order order, byte fallback) {
        return order.getCancelReason() != 0 ? order.getCancelReason() : fallback;
    }

    // One reset per type (Risk Root, EFID, EFID Group, CustomGroupID) and target per 100 ms (p.98); S=T and F=E in the simulator
    private static String riskResetKey(char type, ResetRiskRequest m) {
        return switch (type) {
            case 'S', 'T' -> "S|" + m.getClearingFirm() + "|" + m.getRiskRoot();
            case 'F', 'E' -> "F|" + m.getClearingFirm();
            case 'G' -> "G|" + m.getClearingFirm();
            case 'C' -> "C|" + m.getClearingFirm() + "|" + m.getCustomGroupId();
            default -> String.valueOf(type);
        };
    }

    // Identical = same CustomGroupID, Symbol, Clearing Firm, MatchingUnit, Lockout, Instrument Type and GTC filters (p.95)
    private static String identicalPurgeKey(PurgeOrdersRequest m) {
        return m.getCustomGroupIds() + "|" + m.getRiskRoot() + "|" + m.getClearingFirm() + "|" + m.getTargetMatchingUnit()
                + "|" + instChar(m, 3) + "|" + instChar(m, 4) + "|" + instChar(m, 5);
    }

    // Identical = same Symbol (RiskRoot), ClearingFirm, Lockout, Instrument Type and GTC filters (p.74)
    private static String identicalMassCancelKey(MassCancelOrderRequest m) {
        return m.getRiskRoot() + "|" + m.getClearingFirm() + "|" + instChar(m, 3) + "|" + instChar(m, 4) + "|" + instChar(m, 5);
    }

    private static Character instChar(MassCancelOrderRequest m, int position) {
        String inst = m.getMassCancelInst();
        return inst == null || inst.length() < position ? null : inst.charAt(position - 1);
    }
}
