package com.boe.simulator.load;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;

/**
 * The floor under the order-ack latency: the same round trip as Phase 4 (a 205-byte New Order out, one message
 * back, one virtual thread per session on each side, over loopback) with no work at all in between. What
 * LoadTestRunner measures above this is the simulator's own cost.
 *
 *   java -cp target/test-classes com.boe.simulator.load.LoopbackFloor [sessions] [orders/session]
 */
public final class LoopbackFloor {
    private static final int NEW_ORDER_BYTES = 205;

    public static void main(String[] args) throws Exception {
        int sessions = args.length > 0 ? Integer.parseInt(args[0]) : 10;
        int orders = args.length > 1 ? Integer.parseInt(args[1]) : 3_000;

        ServerSocket listener = new ServerSocket(0, sessions, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(() -> {
            while (!listener.isClosed()) {
                try {
                    Socket socket = listener.accept();
                    socket.setTcpNoDelay(true);
                    Thread.ofVirtual().start(() -> echo(socket));
                } catch (IOException closed) {
                    return;
                }
            }
        });

        ConcurrentLinkedQueue<Long> micros = new ConcurrentLinkedQueue<>();
        try (var sessionThreads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int s = 0; s < sessions; s++) {
                sessionThreads.submit(() -> {
                    try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort())) {
                        OutputStream out = socket.getOutputStream();
                        DataInputStream in = new DataInputStream(socket.getInputStream());
                        byte[] order = new byte[NEW_ORDER_BYTES];
                        byte[] reply = new byte[NEW_ORDER_BYTES];
                        for (int i = 0; i < orders; i++) {
                            long start = System.nanoTime();
                            out.write(order);
                            out.flush();
                            in.readFully(reply);
                            micros.add((System.nanoTime() - start) / 1_000);
                        }
                    }
                    return null;
                });
            }
        }
        listener.close();

        long[] sorted = micros.stream().mapToLong(Long::longValue).sorted().toArray();
        System.out.printf("Loopback floor  sessions=%d  round trips=%,d%n", sessions, sorted.length);
        System.out.printf("  p50 %,dμs  p95 %,dμs  p99 %,dμs  max %,dμs%n", at(sorted, 50), at(sorted, 95),
                at(sorted, 99), sorted[sorted.length - 1]);
    }

    private static long at(long[] sorted, int percentile) {
        return sorted[Math.min(sorted.length - 1, sorted.length * percentile / 100)];
    }

    private static void echo(Socket socket) {
        try (socket) {
            DataInputStream in = new DataInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            byte[] message = new byte[NEW_ORDER_BYTES];
            while (true) {
                in.readFully(message);
                out.write(message);
                out.flush();
            }
        } catch (IOException closed) {
            // the session ended
        }
    }
}
