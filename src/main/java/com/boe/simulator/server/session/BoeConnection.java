package com.boe.simulator.server.session;

import java.io.IOException;
import java.util.function.IntFunction;

/** A live BOE port connection, whatever protocol version it speaks. */
public interface BoeConnection {
    ClientSession getSession();
    boolean isRunning();
    void sendSequenced(IntFunction<byte[]> encoder) throws IOException;
    void sendMessage(byte[] bytes) throws IOException;
    void logoutAndClose(byte reason, String text);
    void stop();
}
