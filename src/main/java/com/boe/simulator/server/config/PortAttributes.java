package com.boe.simulator.server.config;

import java.util.Set;
import java.util.regex.Pattern;

import com.boe.simulator.protocol.types.PreventMatch;

public record PortAttributes(
        CancelScope cancelOnDisconnect,
        int maximumOrderSize,
        int portOrderRateThreshold,
        int symbolOrderRateThreshold,
        PreventMatch defaultMtp,
        boolean doneForDayRestatements,
        boolean carriedOrderRestatements,
        boolean cancelOnReject,
        boolean efidRiskReset,
        Set<String> allowedClearingFirms,
        String defaultAccount,
        String defaultClearingFirm,
        String defaultClearingOptionalData
) {
    public enum CancelScope { ALL, DAY, NONE }

    public static final PortAttributes SPEC_DEFAULTS = new PortAttributes(
            CancelScope.ALL, 25_000, 5_000, 5_000, null, false, false, false, false, Set.of(), null, null, null);

    private static final Pattern EFID = Pattern.compile("[A-Za-z]{1,4}");

    public PortAttributes {
        allowedClearingFirms = allowedClearingFirms == null ? Set.of() : Set.copyOf(allowedClearingFirms);
        if (defaultClearingFirm != null && !EFID.matcher(defaultClearingFirm).matches())
            throw new IllegalArgumentException("Default EFID must be 1 to 4 letters (Alpha), got '" + defaultClearingFirm + "'");
    }

    public boolean allowsClearingFirm(String clearingFirm) {
        return allowedClearingFirms.isEmpty() || allowedClearingFirms.contains(clearingFirm);
    }

    public PortAttributes withCancelOnDisconnect(CancelScope v) { return new PortAttributes(v, maximumOrderSize, portOrderRateThreshold, symbolOrderRateThreshold, defaultMtp, doneForDayRestatements, carriedOrderRestatements, cancelOnReject, efidRiskReset, allowedClearingFirms, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withMaximumOrderSize(int v) { return new PortAttributes(cancelOnDisconnect, v, portOrderRateThreshold, symbolOrderRateThreshold, defaultMtp, doneForDayRestatements, carriedOrderRestatements, cancelOnReject, efidRiskReset, allowedClearingFirms, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withOrderRateThresholds(int port, int symbol) { return new PortAttributes(cancelOnDisconnect, maximumOrderSize, port, symbol, defaultMtp, doneForDayRestatements, carriedOrderRestatements, cancelOnReject, efidRiskReset, allowedClearingFirms, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withDefaultMtp(PreventMatch v) { return new PortAttributes(cancelOnDisconnect, maximumOrderSize, portOrderRateThreshold, symbolOrderRateThreshold, v, doneForDayRestatements, carriedOrderRestatements, cancelOnReject, efidRiskReset, allowedClearingFirms, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withRestatements(boolean doneForDay, boolean carried) { return new PortAttributes(cancelOnDisconnect, maximumOrderSize, portOrderRateThreshold, symbolOrderRateThreshold, defaultMtp, doneForDay, carried, cancelOnReject, efidRiskReset, allowedClearingFirms, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withCancelOnReject(boolean v) { return new PortAttributes(cancelOnDisconnect, maximumOrderSize, portOrderRateThreshold, symbolOrderRateThreshold, defaultMtp, doneForDayRestatements, carriedOrderRestatements, v, efidRiskReset, allowedClearingFirms, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withEfidRiskReset(boolean v) { return new PortAttributes(cancelOnDisconnect, maximumOrderSize, portOrderRateThreshold, symbolOrderRateThreshold, defaultMtp, doneForDayRestatements, carriedOrderRestatements, cancelOnReject, v, allowedClearingFirms, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withAllowedClearingFirms(Set<String> v) { return new PortAttributes(cancelOnDisconnect, maximumOrderSize, portOrderRateThreshold, symbolOrderRateThreshold, defaultMtp, doneForDayRestatements, carriedOrderRestatements, cancelOnReject, efidRiskReset, v, defaultAccount, defaultClearingFirm, defaultClearingOptionalData); }
    public PortAttributes withDefaults(String account, String clearingFirm, String clearingOptionalData) { return new PortAttributes(cancelOnDisconnect, maximumOrderSize, portOrderRateThreshold, symbolOrderRateThreshold, defaultMtp, doneForDayRestatements, carriedOrderRestatements, cancelOnReject, efidRiskReset, allowedClearingFirms, account, clearingFirm, clearingOptionalData); }
}
