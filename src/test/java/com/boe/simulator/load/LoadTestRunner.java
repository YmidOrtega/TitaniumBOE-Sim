package com.boe.simulator.load;

import com.boe.simulator.protocol.message.ClientHeartbeatMessage;
import com.boe.simulator.protocol.message.LoginRequestMessage;
import com.boe.simulator.protocol.message.NewOrderMessage;
import com.boe.simulator.protocol.message.OrderRejectedMessage;
import com.boe.simulator.protocol.v3.V3Codec;
import com.boe.simulator.protocol.v3.V3Message;
import com.boe.simulator.server.CboeServer;
import com.sun.management.UnixOperatingSystemMXBean;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static com.boe.simulator.protocol.v3.V3Field.*;
import static com.boe.simulator.protocol.v3.V3Messages.*;

/**
 * TitaniumBOE-Sim — Load Test Runner
 *
 * Tests five dimensions independently:
 *   1. TCP Connection Capacity  — raw sockets to the BOE port, no login
 *   2. BOE Login Throughput     — full login/hold/close cycle (needs unique users)
 *   3. REST API Throughput      — concurrent HTTP requests to the REST port
 *   4. Order Ack Latency        — spec-correct New Order → Order Ack RTT (μs precision),
 *                                 on BOEv3 (unitized port), or on BOEv2 with the same load
 *   5. Memory Stability         — 10,000 orders, heap growth bounded check
 *
 * HOW TO RUN:
 *   ulimit -n 65535
 *   mvn test-compile
 *   java -cp "target/test-classes:target/classes:$(mvn -q dependency:build-classpath \
 *       -DincludeScope=test -Dmdep.outputFile=/dev/stdout)" \
 *       com.boe.simulator.load.LoadTestRunner [options]
 *
 * OPTIONS:
 *   --tcp=N            raw TCP connections to open             (default: 1000)
 *   --logins=N         BOE login sessions (users created)      (default: 100)
 *   --rest=N           total REST requests                     (default: 5000)
 *   --concurrency=N    max parallel REST requests              (default: 200)
 *   --hold=N           seconds to hold TCP connections open    (default: 5)
 *   --ack-sessions=N   parallel sessions for latency test      (default: 10)
 *   --ack-orders=N     orders per session for latency test     (default: 90)
 *   --ack-protocol=P   v3, v2 or both; compare protocols on separate fresh servers,
 *                      since the second one runs on a JIT the first warmed (default: v3)
 *   --mem-orders=N     total orders for memory stability test  (default: 10000)
 *   --max-open=N       server open-order limit per BOE session (default: 2000)
 *   --skip-tcp         skip Phase 1
 *   --skip-login       skip Phase 2
 *   --skip-rest        skip Phase 3
 *   --skip-ack         skip Phase 4
 *   --skip-memory      skip Phase 5
 */
public class LoadTestRunner {
    static final String HOST      = "localhost";
    static final int    BOE_PORT  = CboeServer.DEFAULT_BOE_PORT;
    static final int    BOE3_PORT = CboeServer.DEFAULT_BOE3_UNITIZED_PORT;
    static final int    REST_PORT = CboeServer.DEFAULT_API_PORT;

    static final byte MSG_SERVER_HB   = 0x09;
    static final byte MSG_LOGIN_RESP  = 0x24;
    static final byte MSG_ORDER_ACK   = 0x25;
    static final byte MSG_ORDER_REJ   = 0x26;

    // Login response layout offsets (within full wire frame)
    static final int  LOGIN_RESP_STATUS_OFFSET = 10;
    static final byte STATUS_ACCEPTED          = 'A';

    public static void main(String[] args) throws Exception {
        int tcpTarget    = intArg(args, "--tcp",           1_000);
        int loginTarget  = intArg(args, "--logins",          100);
        int restTotal    = intArg(args, "--rest",          5_000);
        int concurrency  = intArg(args, "--concurrency",     200);
        int holdSecs     = intArg(args, "--hold",              5);
        int ackSessions  = intArg(args, "--ack-sessions",     10);
        int ackOrders    = intArg(args, "--ack-orders",        90);
        int memOrders    = intArg(args, "--mem-orders",   10_000);
        int maxOpen      = intArg(args, "--max-open",      2_000);
        String ackProtocol = strArg(args, "--ack-protocol", "v3");

        boolean skipTcp    = hasFlag(args, "--skip-tcp");
        boolean skipLogin  = hasFlag(args, "--skip-login");
        boolean skipRest   = hasFlag(args, "--skip-rest");
        boolean skipAck    = hasFlag(args, "--skip-ack");
        boolean skipMemory = hasFlag(args, "--skip-memory");

        printBanner();
        printSystemInfo(tcpTarget);
        System.out.println();

        TcpCapacityResult     tcpResult    = null;
        LoginThroughputResult loginResult  = null;
        RestResult            restResult   = null;
        OrderAckLatencyResult ackV3Result  = null;
        OrderAckLatencyResult ackResult    = null;
        MemoryStabilityResult memResult    = null;

        if (!skipTcp)    { tcpResult   = runTcpCapacityTest(tcpTarget, holdSecs);           System.out.println(); }
        if (!skipLogin)  { loginResult = runLoginThroughputTest(loginTarget, holdSecs);      System.out.println(); }
        if (!skipRest)   { restResult  = runRestTest(restTotal, concurrency);                System.out.println(); }
        if (!skipAck && !ackProtocol.equals("v2")) {
            ackV3Result = runOrderAckLatencyTest(AckProtocol.V3, ackSessions, ackOrders); System.out.println();
        }
        if (!skipAck && !ackProtocol.equals("v3")) {
            ackResult = runOrderAckLatencyTest(AckProtocol.V2, ackSessions, ackOrders);   System.out.println();
        }
        if (!skipMemory) { memResult   = runMemoryStabilityTest(memOrders, maxOpen);         System.out.println(); }

        System.out.println("═══════════════════════════════════════════════════════════");
        System.out.println("  FINAL REPORT");
        System.out.println("═══════════════════════════════════════════════════════════");
        if (tcpResult   != null) { printTcpCapacityReport(tcpResult);    System.out.println(); }
        if (loginResult != null) { printLoginReport(loginResult);         System.out.println(); }
        if (restResult  != null) { printRestReport(restResult);           System.out.println(); }
        if (ackV3Result != null) { printOrderAckReport(ackV3Result);      System.out.println(); }
        if (ackResult   != null) { printOrderAckReport(ackResult);        System.out.println(); }
        if (memResult   != null) { printMemoryReport(memResult); }
        System.out.println("═══════════════════════════════════════════════════════════");
    }

    static TcpCapacityResult runTcpCapacityTest(int target, int holdSecs) throws InterruptedException {
        System.out.printf("┌─ Phase 1: TCP Connection Capacity  port=%d  target=%,d%n", BOE_PORT, target);
        System.out.println("│  (raw sockets — no BOE login)");
        System.out.println("│");

        AtomicInteger accepted  = new AtomicInteger();
        AtomicInteger refused   = new AtomicInteger();
        AtomicInteger errors    = new AtomicInteger();
        ConcurrentLinkedQueue<Long> connectMs = new ConcurrentLinkedQueue<>();
        List<Socket> held = new CopyOnWriteArrayList<>();

        long t0 = System.currentTimeMillis();
        CountDownLatch latch = new CountDownLatch(target);
        ExecutorService exec  = Executors.newVirtualThreadPerTaskExecutor();

        for (int i = 0; i < target; i++) {
            exec.submit(() -> {
                try {
                    long start = System.nanoTime();
                    Socket s   = new Socket(HOST, BOE_PORT);
                    connectMs.add((System.nanoTime() - start) / 1_000_000);
                    accepted.incrementAndGet();
                    held.add(s);
                } catch (ConnectException e) {
                    refused.incrementAndGet();
                } catch (IOException e) {
                    errors.incrementAndGet();
                } finally {
                    latch.countDown();
                    int done = target - (int) latch.getCount();
                    if (done % 200 == 0 && done > 0)
                        System.out.printf("│  %,5d / %,d  open: %,d%n", done, target, held.size());
                }
            });
        }

        latch.await(60, TimeUnit.SECONDS);

        System.out.printf("│%n│  Peak open: %,d  —  holding for %ds...%n", held.size(), holdSecs);
        Thread.sleep(holdSecs * 1_000L);

        AtomicInteger stillOpen = new AtomicInteger();
        for (Socket s : held) {
            if (!s.isClosed() && s.isConnected()) stillOpen.incrementAndGet();
            closeQuietly(s);
        }
        exec.shutdownNow();

        return new TcpCapacityResult(target, accepted.get(), refused.get(), errors.get(),
                stillOpen.get(), System.currentTimeMillis() - t0, connectMs);
    }

    static LoginThroughputResult runLoginThroughputTest(int target, int holdSecs) throws Exception {
        System.out.printf("┌─ Phase 2: BOE Login Throughput  port=%d  sessions=%,d%n", BOE_PORT, target);
        System.out.println("│");

        System.out.printf("│  Registering %,d test users via REST...%n", target);
        List<String[]> creds = new ArrayList<>(target);
        for (int i = 0; i < target; i++) {
            int letter = i / 1000;
            int num    = i % 1000;
            String user = String.format("%c%03d", 'A' + letter, num);
            String pass = String.format("Ld%05d", i);
            creds.add(new String[]{user, pass});
        }

        HttpClient http = HttpClient.newBuilder()
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        AtomicInteger registered = new AtomicInteger();
        AtomicInteger regFailed  = new AtomicInteger();
        CountDownLatch regLatch  = new CountDownLatch(target);
        ExecutorService regExec  = Executors.newVirtualThreadPerTaskExecutor();

        for (String[] c : creds) {
            regExec.submit(() -> {
                try {
                    String body = String.format("{\"username\":\"%s\",\"password\":\"%s\"}", c[0], c[1]);
                    HttpRequest req = HttpRequest.newBuilder()
                            .uri(URI.create("http://" + HOST + ":" + REST_PORT + "/api/auth/register"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .timeout(Duration.ofSeconds(5))
                            .build();
                    HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
                    if (resp.statusCode() == 201 || resp.statusCode() == 409) registered.incrementAndGet();
                    else regFailed.incrementAndGet();
                } catch (Exception e) {
                    regFailed.incrementAndGet();
                } finally {
                    regLatch.countDown();
                }
            });
        }
        regLatch.await(60, TimeUnit.SECONDS);
        regExec.shutdownNow();
        System.out.printf("│  Registered: %,d  failed: %,d%n", registered.get(), regFailed.get());
        System.out.println("│");

        System.out.printf("│  Opening %,d concurrent BOE sessions...%n", registered.get());

        AtomicInteger loginOk     = new AtomicInteger();
        AtomicInteger loginFailed = new AtomicInteger();
        AtomicInteger connErrors  = new AtomicInteger();
        ConcurrentLinkedQueue<Long> loginMs = new ConcurrentLinkedQueue<>();
        List<Socket> openSessions = new CopyOnWriteArrayList<>();

        long t0 = System.currentTimeMillis();
        CountDownLatch loginLatch = new CountDownLatch(registered.get());
        ExecutorService loginExec = Executors.newVirtualThreadPerTaskExecutor();

        for (int i = 0; i < registered.get(); i++) {
            final int idx = i;
            loginExec.submit(() -> {
                try {
                    Socket s = new Socket(HOST, BOE_PORT);
                    s.setSoTimeout(10_000);

                    String[] c   = creds.get(idx);
                    String subID = String.format("S%03d", idx % 1000);
                    byte[] loginBytes = new LoginRequestMessage(c[0], c[1], subID).toBytes();

                    long t1 = System.nanoTime();
                    s.getOutputStream().write(loginBytes);
                    s.getOutputStream().flush();
                    byte[] resp = readAtLeast(s.getInputStream(), 11);
                    loginMs.add((System.nanoTime() - t1) / 1_000_000);

                    if (resp != null && resp.length >= 11
                            && resp[4] == MSG_LOGIN_RESP
                            && resp[LOGIN_RESP_STATUS_OFFSET] == STATUS_ACCEPTED) {
                        loginOk.incrementAndGet();
                        openSessions.add(s);
                    } else {
                        loginFailed.incrementAndGet();
                        closeQuietly(s);
                    }
                } catch (IOException e) {
                    connErrors.incrementAndGet();
                } finally {
                    loginLatch.countDown();
                    int done = registered.get() - (int) loginLatch.getCount();
                    if (done % 50 == 0 && done > 0)
                        System.out.printf("│  %,3d / %,d  sessions alive: %,d%n",
                                done, registered.get(), openSessions.size());
                }
            });
        }

        loginLatch.await(120, TimeUnit.SECONDS);
        long peakMs = System.currentTimeMillis() - t0;
        int peak    = openSessions.size();

        System.out.printf("│%n│  Peak concurrent sessions: %,d  —  holding for %ds...%n", peak, holdSecs);
        holdWithHeartbeats(openSessions, holdSecs);

        for (Socket s : openSessions) closeQuietly(s);
        loginExec.shutdownNow();

        return new LoginThroughputResult(target, registered.get(), loginOk.get(),
                loginFailed.get(), connErrors.get(), peak, peakMs, loginMs);
    }

    static final String[] PUBLIC_ENDPOINTS = {
            "http://" + HOST + ":" + REST_PORT + "/api/health",
            "http://" + HOST + ":" + REST_PORT + "/api/symbols",
            "http://" + HOST + ":" + REST_PORT + "/api/symbols/AAPL",
            "http://" + HOST + ":" + REST_PORT + "/api/symbols/MSFT",
    };

    static RestResult runRestTest(int total, int concurrency) throws Exception {
        System.out.printf("┌─ Phase 3: REST API Throughput  port=%d  requests=%,d  concurrency=%d%n",
                REST_PORT, total, concurrency);
        System.out.println("│");

        HttpClient client = HttpClient.newBuilder()
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        System.out.println("│  Warm-up (100 requests)...");
        for (int i = 0; i < 100; i++)
            client.send(HttpRequest.newBuilder().uri(URI.create(PUBLIC_ENDPOINTS[0])).GET().build(),
                    HttpResponse.BodyHandlers.discarding());

        AtomicInteger success = new AtomicInteger();
        AtomicInteger failed  = new AtomicInteger();
        ConcurrentLinkedQueue<Long> latMs = new ConcurrentLinkedQueue<>();
        Semaphore sem   = new Semaphore(concurrency);
        ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
        CountDownLatch latch = new CountDownLatch(total);

        long t0 = System.currentTimeMillis();
        for (int i = 0; i < total; i++) {
            final int idx = i;
            sem.acquire();
            exec.submit(() -> {
                try {
                    HttpRequest req = HttpRequest.newBuilder()
                            .uri(URI.create(PUBLIC_ENDPOINTS[idx % PUBLIC_ENDPOINTS.length]))
                            .timeout(Duration.ofSeconds(5)).GET().build();
                    long start = System.nanoTime();
                    HttpResponse<Void> r = client.send(req, HttpResponse.BodyHandlers.discarding());
                    latMs.add((System.nanoTime() - start) / 1_000_000);
                    if (r.statusCode() < 400) success.incrementAndGet();
                    else failed.incrementAndGet();
                    int done = success.get() + failed.get();
                    if (done % 1_000 == 0 && done > 0) {
                        double rps = done * 1000.0 / Math.max(System.currentTimeMillis() - t0, 1);
                        System.out.printf("│  %,5d / %,d  throughput: %.0f req/s%n", done, total, rps);
                    }
                } catch (Exception e) {
                    failed.incrementAndGet();
                } finally {
                    sem.release();
                    latch.countDown();
                }
            });
        }
        latch.await(120, TimeUnit.SECONDS);
        exec.shutdownNow();
        return new RestResult(total, success.get(), failed.get(), System.currentTimeMillis() - t0, latMs);
    }

    enum AckProtocol {
        V3("BOEv3", "V"), V2("BOEv2", "Q");

        final String label;
        final String prefix;

        AckProtocol(String label, String prefix) { this.label = label; this.prefix = prefix; }
    }

    /** One logged-in BOE session that sends a New Order and waits for its acknowledgement. */
    interface AckSession extends Closeable {
        byte[] newOrder(String clOrdID, int seqNum);
        void send(byte[] order) throws IOException;
        /** True on Order Acknowledgement, false on Order Rejected or end of stream. */
        boolean awaitAck() throws IOException;
        /** Why the last order was not acknowledged, for the report. */
        String lastRejection();
    }

    static OrderAckLatencyResult runOrderAckLatencyTest(AckProtocol protocol, int sessions, int ordersPerSession)
            throws Exception {
        System.out.printf("┌─ Phase 4: Order Ack Latency, %s  port=%d  sessions=%d  orders/session=%d%n",
                protocol.label, protocol == AckProtocol.V3 ? BOE3_PORT : BOE_PORT, sessions, ordersPerSession);
        System.out.println("│  (spec-correct New Order wire format: Side='1', OrdType='2')");
        System.out.println("│");

        HttpClient http = HttpClient.newBuilder()
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        List<String[]> creds = new ArrayList<>(sessions);
        for (int i = 0; i < sessions; i++) {
            String user = String.format(protocol.prefix + "%02d", i);
            String pass = "AckTest1";
            creds.add(new String[]{user, pass});
            registerUser(http, user, pass);
        }
        System.out.printf("│  Registered %d test users%n", sessions);

        AtomicInteger ackOk     = new AtomicInteger();
        AtomicInteger ackFailed = new AtomicInteger();
        AtomicInteger connErr   = new AtomicInteger();
        ConcurrentLinkedQueue<Long> ackUs = new ConcurrentLinkedQueue<>();
        ConcurrentHashMap<String, Integer> rejections = new ConcurrentHashMap<>();

        long t0 = System.currentTimeMillis();
        CountDownLatch latch = new CountDownLatch(sessions);
        ExecutorService exec  = Executors.newVirtualThreadPerTaskExecutor();

        for (int si = 0; si < sessions; si++) {
            final int sidx = si;
            final String[] cred = creds.get(si);
            exec.submit(() -> {
                String subID = String.format(protocol.prefix + "S%02d", sidx);
                try (AckSession s = protocol == AckProtocol.V3 ? V3AckSession.login(cred[0], cred[1], subID)
                                                               : V2AckSession.login(cred[0], cred[1], subID)) {
                    if (s == null) { connErr.incrementAndGet(); return; }

                    for (int oi = 0; oi < ordersPerSession; oi++) {
                        String clOrdID = String.format(protocol.prefix + "%02d%07d", sidx, oi);
                        byte[] orderBytes = s.newOrder(clOrdID, oi + 1);

                        long start = System.nanoTime();
                        s.send(orderBytes);
                        boolean acked = s.awaitAck();
                        long elapsed = (System.nanoTime() - start) / 1_000; // μs

                        if (acked) {
                            ackOk.incrementAndGet();
                            ackUs.add(elapsed);
                        } else {
                            ackFailed.incrementAndGet();
                            rejections.merge(s.lastRejection(), 1, Integer::sum);
                        }
                    }
                    int done = ackOk.get() + ackFailed.get();
                    System.out.printf("│  Session %02d done — total acked: %,d%n", sidx, done);
                } catch (Exception e) {
                    connErr.incrementAndGet();
                    LOGGER.warning("Session " + sidx + " error: " + e.getMessage());
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await(300, TimeUnit.SECONDS);
        exec.shutdownNow();

        return new OrderAckLatencyResult(protocol, sessions, ordersPerSession,
                ackOk.get(), ackFailed.get(), connErr.get(),
                System.currentTimeMillis() - t0, ackUs, rejections);
    }

    // ── Phase 5: Memory Stability ─────────────────────────────────────────────
    // Sends N orders that rest in the book; measures heap growth.
    // Orders are spread over several sessions so none exceeds the server's
    // open-order limit per BOE session (--max-open).
    // A bounded heap growth (< 100 bytes/order after GC) indicates no object leak.

    static MemoryStabilityResult runMemoryStabilityTest(int totalOrders, int maxOpenPerSession) throws Exception {
        int warmUp   = 100;
        int sessions = (warmUp + totalOrders + maxOpenPerSession - 1) / maxOpenPerSession;
        System.out.printf("┌─ Phase 5: Memory Stability  orders=%,d  sessions=%d (≤%,d open each)%n",
                totalOrders, sessions, maxOpenPerSession);
        System.out.println("│");

        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        List<Socket> sockets = new ArrayList<>();
        int ackOk     = 0;
        int ackFailed = 0;

        for (int k = 0; k < sessions; k++) registerUser(http, String.format("M%03d", k), "MemTest1"); // usernames are at most 4 chars
        System.out.printf("│  %d users registered%n", sessions);

        try {
            System.out.println("│  Warm-up (100 orders)...");
            for (int i = 0; i < warmUp; i++) {
                if (sendRestingOrder(sessionFor(sockets, i / maxOpenPerSession), String.format("WU%07d", i),
                        i % maxOpenPerSession + 1)) ackOk++;
                else ackFailed++;
            }

            System.gc(); System.gc();
            Runtime rt = Runtime.getRuntime();
            long heapBefore = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
            System.out.printf("│  Heap before: %,d MB%n", heapBefore);

            long t0 = System.currentTimeMillis();
            System.out.printf("│  Sending %,d orders...%n", totalOrders);

            for (int i = 0; i < totalOrders; i++) {
                int n = warmUp + i;
                if (sendRestingOrder(sessionFor(sockets, n / maxOpenPerSession), String.format("MS%07d", i),
                        n % maxOpenPerSession + 1)) ackOk++;
                else ackFailed++;

                if ((i + 1) % 2_000 == 0)
                    System.out.printf("│  %,5d / %,d  ack: %,d%n", i + 1, totalOrders, ackOk);
            }
            long elapsedMs = System.currentTimeMillis() - t0;

            System.gc(); System.gc();
            long heapAfter = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);

            System.out.printf("│  Heap after : %,d MB (delta %+d MB)%n",
                    heapAfter, heapAfter - heapBefore);

            return new MemoryStabilityResult(totalOrders, ackOk, ackFailed,
                    heapBefore, heapAfter, elapsedMs);
        } finally {
            for (Socket s : sockets) s.close();
        }
    }

    static Socket sessionFor(List<Socket> sockets, int k) throws Exception {
        while (sockets.size() <= k) {
            String user = String.format("M%03d", sockets.size());
            Socket s = loginBoe(user, "MemTest1", user);
            if (s == null) throw new IOException("Login failed for " + user);
            s.setSoTimeout(10_000);
            sockets.add(s);
        }
        return sockets.get(k);
    }

    static void holdWithHeartbeats(List<Socket> sessions, int holdSecs) throws InterruptedException {
        byte[] heartbeat = new ClientHeartbeatMessage().toBytes();
        for (int sec = 0; sec < holdSecs; sec++) {
            for (Socket s : sessions) {
                try {
                    s.getOutputStream().write(heartbeat);
                    s.getOutputStream().flush();
                } catch (IOException ignored) {
                }
            }
            Thread.sleep(1_000);
        }
    }

    static boolean sendRestingOrder(Socket s, String clOrdID, int seqNum) throws IOException {
        OutputStream out = s.getOutputStream();
        out.write(buildNewOrder(clOrdID, seqNum));
        out.flush();
        byte[] ack = readUntilOrderResponse(s.getInputStream());
        return ack != null && ack[4] == MSG_ORDER_ACK;
    }

    // ── Wire helpers ──────────────────────────────────────────────────────────

    /**
     * Builds a spec-correct New Order (0x38) — buy limit at $50.00.
     * Side='1' (Buy), OrdType='2' (Limit), Capacity='C' (Customer).
     */
    static byte[] buildNewOrder(String clOrdID, int seqNum) {
        NewOrderMessage msg = new NewOrderMessage();
        msg.setClOrdID(clOrdID);
        msg.setSide((byte) '1');
        msg.setOrderQty(100);
        msg.setSequenceNumber(seqNum);
        msg.setMatchingUnit((byte) 0);
        msg.setSymbol("AAPL");
        msg.setPrice(new BigDecimal("50.0000"));
        msg.setOrdType((byte) '2');
        msg.setCapacity((byte) 'C');
        return msg.toBytes();
    }

    static final class V2AckSession implements AckSession {
        private final Socket socket;
        private final OutputStream out;
        private final InputStream in;

        private V2AckSession(Socket socket) throws IOException {
            this.socket = socket;
            this.out = socket.getOutputStream();
            this.in = socket.getInputStream();
        }

        static V2AckSession login(String user, String pass, String subID) throws IOException {
            Socket s = loginBoe(user, pass, subID);
            if (s == null) return null;
            s.setSoTimeout(5_000);
            return new V2AckSession(s);
        }

        @Override public byte[] newOrder(String clOrdID, int seqNum) { return buildNewOrder(clOrdID, seqNum); }

        @Override public void send(byte[] order) throws IOException {
            out.write(order);
            out.flush();
        }

        private String lastRejection = "";

        @Override public boolean awaitAck() throws IOException {
            byte[] response = readUntilOrderResponse(in);
            if (response == null) {
                lastRejection = "connection closed";
                return false;
            }
            if (response[4] == MSG_ORDER_ACK) return true;
            OrderRejectedMessage rejected = OrderRejectedMessage.fromBytes(response);
            lastRejection = "reason '" + (char) rejected.getOrderRejectReason() + "' " + rejected.getText();
            return false;
        }

        @Override public String lastRejection() { return lastRejection; }

        @Override public void close() throws IOException { socket.close(); }
    }

    /** The same order as BOEv2's, as a BOEv3 New Order on the unitized port. */
    static final class V3AckSession implements AckSession {
        private final Socket socket;
        private final OutputStream out;
        private final DataInputStream in;
        private final V3Codec codec = V3Codec.memberSide();

        private V3AckSession(Socket socket) throws IOException {
            this.socket = socket;
            this.out = socket.getOutputStream();
            this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        }

        static V3AckSession login(String user, String pass, String subID) throws IOException {
            Socket s = new Socket(HOST, BOE3_PORT);
            s.setSoTimeout(10_000);
            V3AckSession session = new V3AckSession(s);
            try {
                session.send(V3Message.create(LOGIN_REQUEST, 0).text(SESSION_ID, user).text(SESSION_SUB_ID, subID)
                        .text(PASSWORD, pass).character(REPLAY_INSTRUCTION, (byte) 'S').toBytes());
                V3Message response = session.next();
                if (response.layout() != LOGIN_RESPONSE || response.character(LOGIN_RESPONSE_STATUS) != 'A') {
                    session.close();
                    return null;
                }
                while (session.next().layout() != REPLAY_COMPLETE) { /* replayed messages */ }
                s.setSoTimeout(5_000);
                return session;
            } catch (IOException e) {
                session.close();
                throw e;
            }
        }

        @Override public byte[] newOrder(String clOrdID, int seqNum) {
            return V3Message.create(NEW_ORDER).sequenceNumber(seqNum).text(CL_ORD_ID, clOrdID)
                    .character(SIDE, (byte) '1').binary(ORDER_QTY, 100).price(PRICE, new BigDecimal("50.0000"))
                    .character(ORD_TYPE, (byte) '2').text(SYMBOL, "AAPL").character(CAPACITY, (byte) 'C').toBytes();
        }

        @Override public void send(byte[] order) throws IOException {
            out.write(order);
            out.flush();
        }

        private String lastRejection = "";

        @Override public boolean awaitAck() throws IOException {
            while (true) {
                V3Message message = next();
                if (message.layout() == ORDER_ACKNOWLEDGEMENT) return true;
                if (message.layout() == ORDER_REJECTED) {
                    lastRejection = "reason '" + (char) message.character(ORDER_REJECT_REASON) + "' " + message.text(TEXT);
                    return false;
                }
            }
        }

        @Override public String lastRejection() { return lastRejection; }

        private V3Message next() throws IOException { return codec.read(in); }

        @Override public void close() throws IOException { socket.close(); }
    }

    /**
     * Reads one complete BOE wire message from the stream.
     * Frame: SOM(2) + MsgLen(2=LE, excludes SOM) + body(MsgLen-2).
     * Returns null on clean EOF; throws IOException on partial read.
     */
    static byte[] readBoeMessage(InputStream in) throws IOException {
        byte[] header = new byte[4];
        int pos = 0;
        while (pos < 4) {
            int n = in.read(header, pos, 4 - pos);
            if (n < 0) return null;
            pos += n;
        }
        int msgLen = (header[2] & 0xFF) | ((header[3] & 0xFF) << 8);
        if (msgLen < 2) throw new IOException("Malformed BOE frame: msgLen=" + msgLen);
        int bodyLen = msgLen - 2;
        byte[] full = new byte[4 + bodyLen];
        System.arraycopy(header, 0, full, 0, 4);
        int r = 0;
        while (r < bodyLen) {
            int n = in.read(full, 4 + r, bodyLen - r);
            if (n < 0) throw new EOFException("Truncated BOE message");
            r += n;
        }
        return full;
    }

    /**
     * Reads messages until an Order Ack (0x25) or Order Rejected (0x26) arrives.
     * Silently skips Server Heartbeats (0x01) and any other non-order messages.
     */
    static byte[] readUntilOrderResponse(InputStream in) throws IOException {
        while (true) {
            byte[] msg = readBoeMessage(in);
            if (msg == null) return null;
            byte type = msg[4];
            if (type == MSG_ORDER_ACK || type == MSG_ORDER_REJ) return msg;
        }
    }

    /**
     * Registers a user via the REST API. Accepts 201 (created) and 409 (already exists).
     */
    static void registerUser(HttpClient http, String user, String pass) throws Exception {
        String body = String.format("{\"username\":\"%s\",\"password\":\"%s\"}", user, pass);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://" + HOST + ":" + REST_PORT + "/api/auth/register"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .timeout(Duration.ofSeconds(5))
                .build();
        int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status != 201 && status != 409)
            throw new IOException("Register failed for " + user + " — HTTP " + status);
    }

    /**
     * Opens a BOE session: connects, sends Login Request, reads Login Response.
     * Returns the open Socket on success (status='A'), null on login rejection.
     */
    static Socket loginBoe(String user, String pass, String subID) throws IOException {
        Socket s = new Socket(HOST, BOE_PORT);
        s.setSoTimeout(10_000);
        try {
            byte[] loginBytes = new LoginRequestMessage(user, pass, subID).toBytes();
            s.getOutputStream().write(loginBytes);
            s.getOutputStream().flush();
            byte[] resp = readAtLeast(s.getInputStream(), 11);
            if (resp != null && resp.length >= 11
                    && resp[4] == MSG_LOGIN_RESP
                    && resp[LOGIN_RESP_STATUS_OFFSET] == STATUS_ACCEPTED) {
                return s;
            }
            closeQuietly(s);
            return null;
        } catch (IOException e) {
            closeQuietly(s);
            throw e;
        }
    }

    static void printTcpCapacityReport(TcpCapacityResult r) {
        System.out.println("  ┌─ Phase 1: TCP Connection Capacity");
        System.out.printf("  │  Target               : %,d connections%n", r.target);
        System.out.printf("  │  Accepted by server   : %,d  (%.1f%%)%n", r.accepted, pct(r.accepted, r.target));
        System.out.printf("  │  Still open after %ds : %,d  (%.1f%%)%n",
                5, r.stillOpenAfterHold, pct(r.stillOpenAfterHold, r.accepted));
        System.out.printf("  │  Refused (limit/RST)  : %,d%n", r.refused);
        System.out.printf("  │  Errors               : %,d%n", r.errors);
        System.out.printf("  │  Total time           : %,dms%n", r.elapsedMs);
        if (!r.connectMs.isEmpty()) {
            long[] s = sorted(r.connectMs);
            System.out.printf("  │  Connect time p50/p99 : %dms / %dms%n", p(s, 50), p(s, 99));
        }
        boolean pass = r.accepted >= 500;
        System.out.printf("  │  Target ≥ 500 conns   : %s  (accepted=%,d)%n",
                pass ? "PASS" : "FAIL", r.accepted);
        System.out.println("  └──────────────────────────────────────────────────");
    }

    static void printLoginReport(LoginThroughputResult r) {
        double loginRate = r.loginOk * 1000.0 / Math.max(r.peakMs, 1);
        System.out.println("  ┌─ Phase 2: BOE Login Throughput");
        System.out.printf("  │  Users registered     : %,d%n", r.registered);
        System.out.printf("  │  Login OK             : %,d  (%.1f%%)%n", r.loginOk, pct(r.loginOk, r.registered));
        System.out.printf("  │  Login failed         : %,d%n", r.loginFailed);
        System.out.printf("  │  Connection errors    : %,d%n", r.connErrors);
        System.out.printf("  │  Peak concurrent sess : %,d%n", r.peakSessions);
        System.out.printf("  │  Time to peak         : %,dms%n", r.peakMs);
        System.out.printf("  │  Login rate           : %.0f logins/s%n", loginRate);
        if (!r.loginMs.isEmpty()) {
            long[] s = sorted(r.loginMs);
            System.out.printf("  │  Login RTT p50/p95/p99: %dms / %dms / %dms%n", p(s,50), p(s,95), p(s,99));
        }
        boolean pass = loginRate >= 200;
        System.out.printf("  │  Target ≥ 200 logins/s: %s  (actual=%.0f/s)%n",
                pass ? "PASS" : "FAIL", loginRate);
        System.out.println("  └──────────────────────────────────────────────────");
    }

    static void printRestReport(RestResult r) {
        double rps = r.total * 1000.0 / Math.max(r.elapsedMs, 1);
        System.out.println("  ┌─ Phase 3: REST API Throughput");
        System.out.printf("  │  Total requests       : %,d%n", r.total);
        System.out.printf("  │  Success (2xx/3xx)    : %,d  (%.1f%%)%n", r.success, pct(r.success, r.total));
        System.out.printf("  │  Failed               : %,d%n", r.failed);
        System.out.printf("  │  Total time           : %,dms%n", r.elapsedMs);
        System.out.printf("  │  Throughput           : %.0f req/s%n", rps);
        if (!r.latencies.isEmpty()) {
            long[] s = sorted(r.latencies);
            LongSummaryStatistics st = Arrays.stream(s).summaryStatistics();
            System.out.printf("  │  Latency min/p50      : %dms / %dms%n", st.getMin(), p(s, 50));
            System.out.printf("  │  Latency p95/p99      : %dms / %dms%n", p(s, 95), p(s, 99));
            System.out.printf("  │  Latency max          : %dms%n", st.getMax());
        }
        boolean pass = rps >= 800;
        System.out.printf("  │  Target ≥ 800 req/s   : %s  (actual=%.0f/s)%n",
                pass ? "PASS" : "FAIL", rps);
        System.out.println("  └──────────────────────────────────────────────────");
    }

    static void printOrderAckReport(OrderAckLatencyResult r) {
        int total = r.ackOk + r.ackFailed;
        System.out.println("  ┌─ Phase 4: Order Ack Latency, " + r.protocol.label);
        System.out.printf("  │  Sessions             : %d%n", r.sessions);
        System.out.printf("  │  Orders/session       : %d%n", r.ordersPerSession);
        System.out.printf("  │  Total orders sent    : %,d%n", total);
        System.out.printf("  │  Order Ack received   : %,d  (%.1f%%)%n", r.ackOk, pct(r.ackOk, total));
        System.out.printf("  │  Rejected / errors    : %,d / %,d%n", r.ackFailed, r.connErrors);
        r.rejections.forEach((why, n) -> System.out.printf("  │    %,d × %s%n", n, why));
        System.out.printf("  │  Total time           : %,dms%n", r.elapsedMs);
        if (!r.ackUs.isEmpty()) {
            long[] s = sorted(r.ackUs);
            LongSummaryStatistics st = Arrays.stream(s).summaryStatistics();
            System.out.printf("  │  Latency min/p50      : %,dμs / %,dμs%n", st.getMin(), p(s, 50));
            System.out.printf("  │  Latency p95/p99      : %,dμs / %,dμs%n", p(s, 95), p(s, 99));
            System.out.printf("  │  Latency max          : %,dμs%n", st.getMax());
            boolean pass = p(s, 99) < 5_000; // < 5ms = 5000μs
            System.out.printf("  │  P99 < 5ms target     : %s  (p99=%,dμs)%n",
                    pass ? "PASS" : "FAIL", p(s, 99));
        }
        System.out.println("  └──────────────────────────────────────────────────");
    }

    static void printMemoryReport(MemoryStabilityResult r) {
        long deltaMB    = r.heapAfterMB - r.heapBeforeMB;
        long bytesPerOrder = r.totalOrders > 0 && deltaMB > 0
                ? (deltaMB * 1024 * 1024) / r.totalOrders : 0;
        double ackRate  = r.ackOk * 1000.0 / Math.max(r.elapsedMs, 1);
        System.out.println("  ┌─ Phase 5: Memory Stability");
        System.out.printf("  │  Total orders         : %,d%n", r.totalOrders);
        System.out.printf("  │  Ack OK / failed      : %,d / %,d%n", r.ackOk, r.ackFailed);
        System.out.printf("  │  Order throughput     : %.0f orders/s%n", ackRate);
        System.out.printf("  │  Heap before (post GC): %,d MB%n", r.heapBeforeMB);
        System.out.printf("  │  Heap after  (post GC): %,d MB%n", r.heapAfterMB);
        System.out.printf("  │  Heap delta           : %+d MB%n", deltaMB);
        System.out.printf("  │  Bytes/order (approx) : ~%,d B%n", bytesPerOrder);
        boolean pass = deltaMB < 200;
        System.out.printf("  │  Heap growth < 200 MB : %s  (delta=%+dMB)%n",
                pass ? "PASS" : "FAIL", deltaMB);
        System.out.println("  └──────────────────────────────────────────────────");
    }

    static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger(LoadTestRunner.class.getName());

    static void printBanner() {
        System.out.println("╔══════════════════════════════════════════════════════╗");
        System.out.println("║        TitaniumBOE-Sim  —  Load Test Runner          ║");
        System.out.println("╚══════════════════════════════════════════════════════╝");
    }

    static void printSystemInfo(int tcpTarget) {
        System.out.println("System:");
        try {
            UnixOperatingSystemMXBean os = (UnixOperatingSystemMXBean)
                    ManagementFactory.getOperatingSystemMXBean();
            long maxFd  = os.getMaxFileDescriptorCount();
            long openFd = os.getOpenFileDescriptorCount();
            System.out.printf("  File descriptors : %,d open / %,d max%n", openFd, maxFd);
            if (maxFd < tcpTarget + 100)
                System.out.printf("  WARNING: maxFd (%,d) < target+100 (%,d) — run: ulimit -n 65535%n",
                        maxFd, tcpTarget + 100);
        } catch (Exception ignored) {
            System.out.println("  File descriptors : (unavailable on this platform)");
        }
        System.out.printf("  CPUs / JVM heap  : %d cores / %,dMB%n",
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / 1_048_576);
    }

    static byte[] readAtLeast(InputStream in, int minBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[256];
        while (buf.size() < minBytes) {
            int n = in.read(tmp);
            if (n < 0) break;
            buf.write(tmp, 0, n);
        }
        return buf.toByteArray();
    }

    static void closeQuietly(Socket s) {
        try { s.close(); } catch (IOException ignored) {}
    }

    static String strArg(String[] args, String key, String def) {
        for (String a : args) if (a.startsWith(key + "=")) return a.substring(key.length() + 1);
        return def;
    }

    static int intArg(String[] args, String key, int def) {
        for (String a : args) if (a.startsWith(key + "=")) return Integer.parseInt(a.substring(key.length() + 1));
        return def;
    }

    static boolean hasFlag(String[] args, String flag) {
        for (String a : args) if (a.equals(flag)) return true;
        return false;
    }

    static long[] sorted(ConcurrentLinkedQueue<Long> q) {
        return q.stream().mapToLong(Long::longValue).sorted().toArray();
    }

    static long p(long[] sorted, int pct) {
        return sorted[(int) Math.min((long)(sorted.length * pct / 100.0), sorted.length - 1)];
    }

    static double pct(long n, long total) { return total == 0 ? 0 : n * 100.0 / total; }

    record TcpCapacityResult(
            int target, int accepted, int refused, int errors, int stillOpenAfterHold,
            long elapsedMs, ConcurrentLinkedQueue<Long> connectMs
    ) {}

    record LoginThroughputResult(
            int target, int registered, int loginOk, int loginFailed, int connErrors,
            int peakSessions, long peakMs, ConcurrentLinkedQueue<Long> loginMs
    ) {}

    record RestResult(
            int total, int success, int failed, long elapsedMs,
            ConcurrentLinkedQueue<Long> latencies
    ) {}

    record OrderAckLatencyResult(
            AckProtocol protocol, int sessions, int ordersPerSession, int ackOk, int ackFailed, int connErrors,
            long elapsedMs, ConcurrentLinkedQueue<Long> ackUs, Map<String, Integer> rejections
    ) {}

    record MemoryStabilityResult(
            int totalOrders, int ackOk, int ackFailed,
            long heapBeforeMB, long heapAfterMB, long elapsedMs
    ) {}
}
