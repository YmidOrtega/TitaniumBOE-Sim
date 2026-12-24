package com.boe.simulator.server.connection;

import java.io.IOException;
import java.net.Socket;

final class Sockets {
    private Sockets() {}

    static void shutdownInput(Socket socket) {
        try {
            if (!socket.isClosed() && !socket.isInputShutdown()) socket.shutdownInput();
        } catch (IOException ignored) {
            // already closing
        }
    }

    static void join(Thread thread) {
        if (thread == null) return;
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static void close(AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception ignored) {
            // already closed
        }
    }
}
