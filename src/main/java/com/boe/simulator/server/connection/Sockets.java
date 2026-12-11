package com.boe.simulator.server.connection;

import java.io.IOException;
import java.net.Socket;
import java.util.logging.Level;
import java.util.logging.Logger;

final class Sockets {
    private static final Logger LOGGER = Logger.getLogger(Sockets.class.getName());

    private Sockets() {}

    static void clearReadTimeout(Socket socket) {
        try {
            socket.setSoTimeout(0);
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Could not clear the socket read timeout", e);
        }
    }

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
