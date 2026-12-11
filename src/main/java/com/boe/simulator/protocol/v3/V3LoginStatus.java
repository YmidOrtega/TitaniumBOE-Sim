package com.boe.simulator.protocol.v3;

/** LoginResponseStatus (p.35). */
public enum V3LoginStatus {
    ACCEPTED('A'),
    SESSION_IN_USE('B'),
    DISABLED('D'),
    INVALID_UNIT('I'),
    INVALID_MESSAGE('M'),
    NOT_AUTHORIZED('N'),
    SEQUENCE_AHEAD('Q'),
    REPLAY_TOO_DEEP('R'),
    INVALID_SESSION('S'),
    INVALID_REPLAY_INSTRUCTION('X');

    private final byte code;

    V3LoginStatus(char code) {
        this.code = (byte) code;
    }

    public byte code() { return code; }

    /** NumberOfUnits is 0 for every status other than A, Q and R. */
    public boolean reportsUnits() {
        return this == ACCEPTED || this == SEQUENCE_AHEAD || this == REPLAY_TOO_DEEP;
    }

    public static V3LoginStatus of(byte code) {
        for (V3LoginStatus status : values()) if (status.code == code) return status;
        throw new IllegalArgumentException("Unknown LoginResponseStatus " + (char) code);
    }
}
