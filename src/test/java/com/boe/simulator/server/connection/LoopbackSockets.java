package com.boe.simulator.server.connection;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

final class LoopbackSockets {

    private LoopbackSockets() {}

    static Socket acceptFrom(ServerSocket listener, Socket client) throws IOException {
        while (true) {
            Socket server = listener.accept();
            if (server.getPort() == client.getLocalPort()) return server;
            server.close();
        }
    }
}
