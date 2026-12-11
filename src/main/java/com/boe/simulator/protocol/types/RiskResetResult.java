package com.boe.simulator.protocol.types;

/** RiskResetResult values, shared by BOEv2 (p.152) and BOEv3 (p.105). */
public final class RiskResetResult {
    public static final byte IGNORED = (byte) ' ';
    public static final byte AUTOMATIC_RESETS_DISABLED = (byte) 'D';
    public static final byte EMPTY_RESET = (byte) 'E';
    public static final byte INVALID_MATCHING_UNIT = (byte) 'M';
    public static final byte INVALID_RISK_ROOT = (byte) 'U';
    public static final byte SUCCESS = (byte) 'Y';
    public static final byte INVALID_CLEARING_FIRM = (byte) 'c';
    public static final byte IN_REPLAY = (byte) 'y';

    private RiskResetResult() {}
}
