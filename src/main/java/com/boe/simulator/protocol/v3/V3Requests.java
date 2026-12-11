package com.boe.simulator.protocol.v3;

import static com.boe.simulator.protocol.v3.V3Field.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.boe.simulator.protocol.types.BoeTime;
import com.boe.simulator.server.order.request.CancelOrderRequest;
import com.boe.simulator.server.order.request.MassCancelOrderRequest;
import com.boe.simulator.server.order.request.ModifyOrderRequest;
import com.boe.simulator.server.order.request.NewOrderRequest;
import com.boe.simulator.server.order.request.PurgeOrdersRequest;
import com.boe.simulator.server.order.request.ResetRiskRequest;

/** BOEv3 member messages as the order manager's requests: blank (NUL) fields read as absent, like an omitted BOEv2 field. */
public final class V3Requests {
    private V3Requests() {}

    public static Object of(V3Message message, String defaultEfid) {
        V3Layout layout = message.layout();
        if (layout == V3Messages.NEW_ORDER || layout == V3Messages.NEW_ORDER_SHORT) return new NewOrder(message);
        if (layout == V3Messages.CANCEL_ORDER) return new Cancel(message, defaultEfid);
        if (layout == V3Messages.MODIFY_ORDER) return new Modify(message, defaultEfid);
        if (layout == V3Messages.MASS_CANCEL_ORDER) return new MassCancel(message);
        if (layout == V3Messages.PURGE_ORDERS) return new Purge(message);
        if (layout == V3Messages.RESET_RISK) return new ResetRisk(message);
        throw new IllegalArgumentException(layout.name() + " is not an order request");
    }

    /** The message every request was read from. */
    public interface FromV3 {
        V3Message message();
    }

    private static String text(V3Message m, V3Field field) {
        if (!m.layout().has(field)) return null;
        String value = m.text(field);
        return value.isEmpty() ? null : value;
    }

    private static byte character(V3Message m, V3Field field) {
        return m.layout().has(field) ? m.character(field) : 0;
    }

    private static int binary(V3Message m, V3Field field) {
        return m.layout().has(field) ? (int) m.binary(field) : 0;
    }

    private static BigDecimal price(V3Message m, V3Field field) {
        if (!m.layout().has(field)) return null;
        BigDecimal value = m.price(field);
        return value.signum() == 0 ? null : value;
    }

    private static String fieldError(V3Message m) {
        V3Field invalid = m.invalidField();
        return invalid == null ? null : invalid.specName() + " is not " + invalid.type();
    }

    private static String efidError(V3Message m, String defaultEfid, String messageName) {
        String error = fieldError(m);
        if (error != null) return error;
        return text(m, CLEARING_FIRM) == null && defaultEfid == null
                ? "ClearingFirm (EFID) is required on a " + messageName : null;
    }

    public record NewOrder(V3Message message) implements NewOrderRequest, FromV3 {
        @Override public int getSequenceNumber() { return message.sequenceNumber(); }
        @Override public String getClOrdID() { return message.text(CL_ORD_ID); }
        @Override public byte getSide() { return message.character(SIDE); }
        @Override public int getOrderQty() { return (int) message.binary(ORDER_QTY); }
        @Override public BigDecimal getPrice() { return price(message, PRICE); }
        @Override public String getSymbol() { return message.text(SYMBOL); }
        @Override public byte getCapacity() { return message.character(CAPACITY); }
        @Override public byte getRoutingInst() { return character(message, ROUTING_INST); }
        @Override public String getAccount() { return text(message, ACCOUNT); }
        @Override public Instant getMaturityDate() { return BoeTime.fromYyyymmdd(binary(message, MATURITY_DATE)); }
        @Override public BigDecimal getStrikePrice() { return price(message, STRIKE_PRICE); }
        @Override public byte getPutOrCall() { return character(message, PUT_OR_CALL); }
        @Override public byte getOpenClose() { return character(message, OPEN_CLOSE); }
        @Override public String getClearingFirm() { return text(message, CLEARING_FIRM); }
        @Override public byte getOrdType() { return message.character(ORD_TYPE); }
        @Override public byte getTimeInForce() { return message.character(TIME_IN_FORCE); }
        @Override public int getMinQty() { return binary(message, MIN_QTY); }
        @Override public long getExpireTime() { return message.layout().has(EXPIRE_TIME) ? message.binary(EXPIRE_TIME) : 0; }
        @Override public int getMaxFloor() { return binary(message, MAX_FLOOR); }
        @Override public int getDisplayRange() { return binary(message, DISPLAY_RANGE); }
        @Override public BigDecimal getStopPx() { return price(message, STOP_PX); }
        @Override public int getCustomGroupId() { return binary(message, CUSTOM_GROUP_ID); }
        @Override public String getFieldError() { return fieldError(message); }
        @Override public String getRiskReset() { return null; }
        @Override public Map<String, byte[]> getEchoFields() { return Map.of(); }

        @Override
        public byte[] getPreventMatch() {
            String value = text(message, PREVENT_MATCH);
            return value == null ? null : value.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        }
    }

    public record Cancel(V3Message message, String defaultEfid) implements CancelOrderRequest, FromV3 {
        @Override public String getOrigClOrdID() { return message.text(ORIG_CL_ORD_ID); }
        @Override public String getFieldError() { return efidError(message, defaultEfid, "Cancel Order"); }
        @Override public MassCancelOrderRequest asMassCancel() { return null; }
    }

    public record Modify(V3Message message, String defaultEfid) implements ModifyOrderRequest, FromV3 {
        @Override public String getClOrdID() { return message.text(CL_ORD_ID); }
        @Override public String getOrigClOrdID() { return message.text(ORIG_CL_ORD_ID); }
        @Override public boolean hasOrderQty() { return true; }
        @Override public int getOrderQty() { return (int) message.binary(ORDER_QTY); }
        @Override public boolean hasPrice() { return true; }
        @Override public BigDecimal getPrice() { return price(message, PRICE); }
        @Override public byte getOrdType() { return message.character(ORD_TYPE); }
        @Override public boolean hasMaxFloor() { return true; }
        @Override public int getMaxFloor() { return (int) message.binary(MAX_FLOOR); }
        @Override public BigDecimal getStopPx() { return price(message, STOP_PX); }
        @Override public byte getCancelOrigOnReject() { return message.character(CANCEL_ORIG_ON_REJECT); }
        @Override public String getFieldError() { return efidError(message, defaultEfid, "Modify Order"); }
    }

    /** A Mass Cancel Order is the mass form of a cancel, as a BOEv2 Cancel Order with MassCancel was. */
    public record MassCancel(V3Message message) implements CancelOrderRequest, MassCancelOrderRequest, FromV3 {
        @Override public String getOrigClOrdID() { return message.text(MASS_CANCEL_ID); }
        @Override public MassCancelOrderRequest asMassCancel() { return this; }
        @Override public String getMassCancelInst() { return text(message, MASS_CANCEL_INST); }
        @Override public boolean hasMassCancelInst() { return getMassCancelInst() != null; }
        @Override public boolean hasClearingFirm() { return getClearingFirm() != null; }
        @Override public String getClearingFirm() { return text(message, CLEARING_FIRM); }
        @Override public String getRiskRoot() { return text(message, RISK_ROOT); }
        @Override public String getMassCancelId() { return message.text(MASS_CANCEL_ID); }
        @Override public String getFieldError() { return fieldError(message); }
    }

    public record Purge(V3Message message) implements PurgeOrdersRequest, FromV3 {
        @Override public String getMassCancelInst() { return text(message, MASS_CANCEL_INST); }
        @Override public boolean hasMassCancelInst() { return getMassCancelInst() != null; }
        @Override public boolean hasClearingFirm() { return getClearingFirm() != null; }
        @Override public String getClearingFirm() { return text(message, CLEARING_FIRM); }
        @Override public String getRiskRoot() { return text(message, RISK_ROOT); }
        @Override public String getMassCancelId() { return message.text(MASS_CANCEL_ID); }
        @Override public boolean hasMatchingUnitField() { return message.binary(TARGET_MATCHING_UNIT) != 0; }
        @Override public int getTargetMatchingUnit() { return (int) message.binary(TARGET_MATCHING_UNIT); }
        @Override public String getFieldError() { return fieldError(message); }

        @Override
        public List<Integer> getCustomGroupIds() {
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < message.groupEntries(); i++) ids.add((int) message.binary(i, CUSTOM_GROUP_ID));
            return List.copyOf(ids);
        }
    }

    public record ResetRisk(V3Message message) implements ResetRiskRequest, FromV3 {
        @Override public String getRiskStatusID() { return message.text(RISK_STATUS_ID); }
        @Override public String getRiskReset() { return message.text(RISK_RESET); }
        @Override public int getTargetMatchingUnit() { return (int) message.binary(TARGET_MATCHING_UNIT); }
        @Override public String getClearingFirm() { return text(message, CLEARING_FIRM); }
        @Override public String getRiskRoot() { return text(message, RISK_ROOT); }
        @Override public int getCustomGroupId() { return (int) message.binary(CUSTOM_GROUP_ID); }
        @Override public String getFieldError() { return fieldError(message); }
    }
}
