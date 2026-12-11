package com.boe.simulator.protocol.types;

/** Order Reason Codes and Order and Quote Subreason Codes, shared by BOEv2 (p.213, p.215) and BOEv3 (p.112, p.114). */
public final class OrderReason {
    public static final byte DUPLICATE_CLORDID = (byte) 'D';
    public static final byte TOO_LATE_TO_CANCEL = (byte) 'J';
    public static final byte RATE_THRESHOLD = (byte) 'K';
    public static final byte ORDER_SIZE_EXCEEDED = (byte) 'M';
    public static final byte NO_LIQUIDITY = (byte) 'N';
    public static final byte NOT_FOUND = (byte) 'O';
    public static final byte PENDING_FILL = (byte) 'P';
    public static final byte USER_REQUESTED = (byte) 'U';
    public static final byte ORDER_EXPIRED = (byte) 'X';
    public static final byte SYMBOL_NOT_SUPPORTED = (byte) 'Y';
    public static final byte UNFORESEEN = (byte) 'Z';
    public static final byte EFID_OR_CUSTOM_GROUP = (byte) 'f';
    public static final byte MAX_OPEN_ORDERS_EXCEEDED = (byte) 'o';
    public static final byte RISK_ROOT = (byte) 's';
    public static final byte RECEIVED_DURING_REPLAY = (byte) 'y';

    public static final byte SUB_EFID_LEVEL = (byte) 'A';
    public static final byte SUB_SYMBOL_LEVEL = (byte) 'B';
    public static final byte SUB_CUSTOM_GROUP_LEVEL = (byte) 'C';
    public static final byte SUB_FIRM_DISCONNECT = (byte) 'J';

    private OrderReason() {}
}
