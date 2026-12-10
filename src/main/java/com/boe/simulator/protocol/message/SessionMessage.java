package com.boe.simulator.protocol.message;

public abstract sealed class SessionMessage extends BoeProtocolMessage
        permits HeaderOnlyMessage,
                LoginRequestMessage,
                LoginResponseMessage,
                LogoutResponseMessage {
}
