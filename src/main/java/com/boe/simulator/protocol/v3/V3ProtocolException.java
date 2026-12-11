package com.boe.simulator.protocol.v3;

import java.io.IOException;

/** An invalid message header: the port is disconnected (p.30). */
public final class V3ProtocolException extends IOException {
    public V3ProtocolException(String message) {
        super(message);
    }
}
