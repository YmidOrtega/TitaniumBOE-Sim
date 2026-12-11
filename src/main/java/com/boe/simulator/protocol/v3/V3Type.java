package com.boe.simulator.protocol.v3;

/** BOEv3 Data Types (p.13). Short Binary Price is a 4-byte {@link #PRICE}. */
public enum V3Type {
    BINARY,         // unsigned, little endian, 1 to 8 bytes
    PRICE,          // signed two's complement, little endian, 4 implied decimals
    ALPHA,          // A-Z a-z, NUL-padded
    ALPHANUMERIC,   // A-Z a-z 0-9, NUL-padded
    TEXT,           // 0x20-0x7E, NUL-padded
    DATE_TIME,      // nanoseconds since the UNIX epoch, UTC
    DATE,           // YYYYMMDD as an integer
    RESERVED;       // NUL from the member, anything from Cboe

    boolean accepts(byte b) {
        return switch (this) {
            case ALPHA -> b == 0 || (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z');
            case ALPHANUMERIC -> b == 0 || (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9');
            case TEXT -> b == 0 || (b >= 0x20 && b <= 0x7E);
            default -> true;
        };
    }
}
