package com.boe.simulator.server.session;

import java.io.IOException;
import java.util.function.IntFunction;

public interface BoeConnection {
    ClientSession getSession();
    boolean isRunning();
    void sendSequenced(IntFunction<byte[]> encoder) throws IOException;
    void sendMessage(byte[] bytes) throws IOException;
    /** Waits, without holding any lock, until the member has read enough of what it was already sent. */
    default void awaitOutboundRoom() {}
    void logoutAndClose(byte reason, String text);
    void stop();
}
