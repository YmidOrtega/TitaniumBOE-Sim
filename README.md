# TitaniumBOE-Sim

**A Cboe Titanium BOE exchange you can run on your laptop.** It speaks BOEv3, the binary order-entry
protocol of Cboe's U.S. options markets, byte for byte ([spec v1.1.30](https://cdn.cboe.com/resources/techspec/technical-specifications-cboe-titanium-u-s-options-boev3-specification.pdf)),
and keeps BOEv2 (spec v2.11.90) frozen on its own port for clients that have not migrated, as Cboe did
during the migration. Both trade on one price-time matching engine, with trading bots, RocksDB
persistence, a REST API and a WebSocket feed, all in one JAR.

[![CI/CD](https://github.com/YmidOrtega/TitaniumBOE-Sim/workflows/CI%2FCD%20Pipeline/badge.svg)](https://github.com/YmidOrtega/TitaniumBOE-Sim/actions)
[![Code Quality](https://github.com/YmidOrtega/TitaniumBOE-Sim/workflows/Code%20Quality%20%26%20Coverage/badge.svg)](https://github.com/YmidOrtega/TitaniumBOE-Sim/actions)
[![License](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/new-order-wire-dark.svg" />
  <img src="docs/img/new-order-wire-light.svg" alt="Hex dump of the 205-byte NewOrderUSOptionsV1 example from Appendix A of the Cboe BOEv3 spec, with every field decoded: ClOrdID ZZ-4321 abcd, Sell 1,500 of symbol 4321 at 23.10, Limit, GTD until 2022-12-20 13:40:32.321321, Agency; 35 of its fields are blank" width="880" />
</picture>

<sub>The New Order example from Appendix A of the BOEv3 spec, as the simulator decodes it. The layout is
fixed: every field sits at the same offset in every order, and a field the order does not use stays `00`.
The bytes and every decoded value are pinned by
[`V3SpecExamplesTest`](src/test/java/com/boe/simulator/protocol/v3/V3SpecExamplesTest.java).</sub>

> Educational and development use only. It does not connect to Cboe.

## Measured, not claimed

| | Result | Target |
|---|---|---|
| Order Ack P99, BOEv3 (900 orders, 10 sessions, all acknowledged) | 1.9–4.6 ms | < 5 ms |
| Concurrent TCP connections to the BOE port, held open without logging in | 500, none refused | ≥ 500 |
| REST throughput, public endpoints | 4,762–9,311 req/s | ≥ 800 req/s |
| BOE logins | 55–56/s | ≥ 200/s ❌ BCrypt cost 12, on purpose |

Three runs on a 16-core desktop, each against a freshly started server (2026-12-11). The failing row
stays in the table: password hashing is meant to be slow.

Held for 3,000 orders per session, the order ack settles at a p50 of 99–117 µs and a P99 of 2.1–2.2 ms.
Under it is a floor no code can go below: the same round trip over loopback with no work at all,
[`LoopbackFloor`](src/test/java/com/boe/simulator/load/LoopbackFloor.java), takes a p50 of 21–27 µs and a
P99 of 0.2–0.7 ms on the same machine. How to reproduce both is under [Load test](#load-test).

## Run it

Java 21 and Maven 3.9:

```bash
git clone https://github.com/YmidOrtega/TitaniumBOE-Sim.git
cd TitaniumBOE-Sim
mvn clean package -DskipTests
DEMO_MODE=true java -jar target/boe-simulator-*.jar
```

Or with Docker, no local JDK needed: `docker compose up --build`.

| Interface | Address |
|---|---|
| BOEv3 binary protocol | `localhost:8082` (unitized), `localhost:8083` (convenience), `localhost:8084` (secondary, deep replay only) |
| BOEv2 binary protocol (frozen) | `localhost:8081` |
| REST API | http://localhost:9091/api |
| Interactive API docs (Scalar) | http://localhost:9091/api/docs |
| WebSocket feed | ws://localhost:9091/ws/feed |

Demo accounts: `TRD1` / `Pass1234` and `TRD2` / `Pass5678`.

```bash
curl http://localhost:9091/api/health
curl http://localhost:9091/api/symbols/AAPL
curl -u TRD1:Pass1234 http://localhost:9091/api/positions
```

## What it implements

- **BOEv3, spec v1.1.30.** 34 fixed-layout messages with the 12-byte `B0 E3` header; unitized (matching
  unit 1, replay capped at 1,000), convenience and inactive secondary ports; login with per-unit sequences and
  ReplayInstruction F/S/R, plus deep replay (D) past the cap on the secondary port; `InFlight` and `RequestReceivedTime` on every response; EFID required on Cancel and Modify, in the message or from the port default; Mass
  Cancel as its own message. The spec's own hex examples are wire-format tests.
- **BOEv2, spec v2.11.90, frozen.** 7 session and 20 application messages with input and return bitfields,
  sequencing and replay. A BOEv2 order trades against a BOEv3 order, and each side hears about it in its own
  protocol.
- **Matching engine.** Price-time priority; Day, IOC, FOK, GTC and GTD; reserve, MinQty and stop orders;
  self-trade prevention (MTP). One lock per symbol decides every fill, cancel and
  modify, so an accepted cancel never trades; the best bid and ask are read without a lock.
- **Risk controls.** Mass cancel, Purge Orders, self-imposed lockouts and Reset Risk.
- **Trade Desk.** A configured user busts or corrects a trade over REST; both sides get a Trade Cancel or
  Correct in their own protocol, the orders keep their fills, and positions follow the corrected trade.
- **Flow control from the spec.** TCP backpressure at 1,024 / 960 unacknowledged messages, and a per-session
  open-order limit of 2,000 on BOEv2 and the BOEv3 convenience port: the spec's 200,000 divided by 100 so it
  can be reached on a PC. BOEv3 unitized ports have no limit, as in BOEv3.
- **A slow client only hurts itself.** Matching never waits for a socket: each BOE session has its own bounded
  outbound queue and writer thread. A member that stops reading is disconnected and recovers its sequenced
  messages by replay.
- **Persistence.** Users, orders and trades go to RocksDB through an async write-behind queue; after a
  restart, live orders go back into the book.
- **Trading bots.** Market maker, trend follower and random trader, to keep the book moving.
- **REST API and WebSocket feed**, with BCrypt-hashed credentials and rate limiting. On the feed, trades and
  books are public; order updates reach only their logged-in owner.

**Not implemented:** auctions, complex orders, crosses and market-maker quotes (answered with the spec's
rejects), and option series symbology: the book trades symbols like AAPL.

```
 BOEv3 client ──TCP:8082/8083──►  Session layer ──►  Matching engine ──►  RocksDB
 BOEv2 client ──TCP:8081───────►  login, sequencing,  lock per symbol      async
                                  replay, backpressure      ▲
                                                            │
 Browser / REST client ──HTTP:9091──►  REST + WebSocket ◄───┴── Trading bots
```

The full design is in [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## Configuration

Environment variables, via `.env` or `docker compose`:

| Variable | Default | Description |
|---|---|---|
| `DEMO_MODE` | `true` | Shown in the startup banner; demo users are seeded whenever the user store is empty |
| `BIND_ADDRESS` | `127.0.0.1` | `docker compose` only: the address its ports listen on. `0.0.0.0` opens them to the network |
| `BOE_PORT` | `8081` | BOEv2 binary protocol port |
| `BOE3_UNITIZED_PORT` | `8082` | BOEv3 unitized port for matching unit 1: replay limited to 1000 messages, no open order limit; `0` turns it off |
| `BOE3_CONVENIENCE_PORT` | `8083` | BOEv3 convenience port: unlimited replay; `0` turns it off |
| `BOE3_SECONDARY_PORT` | `8084` | BOEv3 inactive secondary port of unit 1: accepts only deep replay logins (ReplayInstruction `D`), with no replay limit; `0` turns it off |
| `BOE_DEFAULT_EFID` | none | Port Default Executing Firm ID (1 to 4 letters): fills a blank ClearingFirm on New Order, and on BOEv3 Cancel and Modify |
| `BOE_TRADE_DESK_USER` | none | The only user who may bust or correct trades (`POST /api/trades/{id}/bust`, `/correct`); unset keeps the Trade Desk closed |
| `API_PORT` | `9091` | REST API port (`PORT` wins if the platform injects it) |
| `ALLOWED_ORIGINS` | localhost dev servers | Comma-separated CORS origins |
| `DEMO_USER_1` / `DEMO_PASS_1` | `TRD1` / `Pass1234` | First demo account (username max 4 chars) |
| `DEMO_USER_2` / `DEMO_PASS_2` | `TRD2` / `Pass5678` | Second demo account |
| `DEMO_ADMIN` / `DEMO_ADMIN_PASS` | `ADMN` / `Admin999` | Demo admin account |

Usernames and passwords must be alphanumeric (the BOE Login Request defines them as Alphanumeric). Users
seeded by an older version with `Pass1234!`-style passwords cannot log in over BOE: delete the RocksDB
directory to reseed them, or register new ones.

The RocksDB directory is a JVM system property, not an environment variable:
`java -Dcboe.db.path=/var/lib/boe/db -jar boe-simulator.jar` (default `./data/cboe_server`).

Everything runs from one container, so any host that builds a `Dockerfile` can run it (Railway, Render,
Fly.io, a VPS with `docker compose up -d --build`). Expose port 9091 for the API, and 8082-8084 (BOEv3) or
8081 (BOEv2) if BOE clients connect from outside. With `docker compose`, that takes
`BIND_ADDRESS=0.0.0.0`: change the demo passwords and put TLS in front first.

## Testing

```bash
mvn test                              # full suite
mvn clean test jacoco:report          # with coverage
mvn test -Dtest=MatchingEngineTest    # one class
```

### Load test

`LoadTestRunner` runs against a server that is already up and checks the targets in the table above:

```bash
mvn test-compile
java -cp "target/test-classes:target/classes:$(mvn -q dependency:build-classpath \
    -DincludeScope=test -Dmdep.outputFile=/dev/stdout)" \
    com.boe.simulator.load.LoadTestRunner \
    --tcp=500 --logins=100 --rest=5000 --ack-sessions=10 --ack-orders=90
```

The order-ack phase sends its orders as BOEv3 on the unitized port; `--ack-protocol=v2` sends the same
load as BOEv2. To compare the two, run each on its own freshly started server: the second protocol would
otherwise run on a JIT the first one warmed.

Run alone on a just-started server, with no earlier phase to warm the JIT, the order-ack P99 is
3.2–4.7 ms on BOEv3 and 4.1–5.0 ms on BOEv2. The memory phase measures the client's heap, not the server's,
so its result is not meaningful.

For the steady state and its floor, on a fresh server:

```bash
java -cp "target/test-classes:target/classes:$(mvn -q dependency:build-classpath \
    -DincludeScope=test -Dmdep.outputFile=/dev/stdout)" \
    com.boe.simulator.load.LoadTestRunner \
    --skip-tcp --skip-login --skip-rest --skip-memory --ack-sessions=10 --ack-orders=3000
java -cp target/test-classes com.boe.simulator.load.LoopbackFloor 10 3000
```

## Project layout

```
src/main/java/com/boe/simulator/
├── protocol/        BOEv2 messages (message/) and the BOEv3 codec (v3/)
├── server/
│   ├── connection/  TCP sessions, login, sequencing, replay
│   ├── matching/    Matching engine
│   ├── order/       Order management
│   ├── risk/        Lockouts and risk resets
│   ├── auth/        Authentication (BCrypt)
│   └── persistence/ RocksDB repositories
├── bot/             Trading bots
└── api/             REST API, WebSocket, OpenAPI docs
```

## Documentation

| Document | Content |
|---|---|
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | Architecture, matching engine, protocol layer and design decisions |
| [`docs/API_DOCUMENTATION.md`](docs/API_DOCUMENTATION.md) | REST API and WebSocket |
| [`docs/BOE Protocol Specification - Quick Reference.md`](<docs/BOE Protocol Specification - Quick Reference.md>) | BOEv2 message reference: header, data types, message codes and field tables |
| [`SECURITY.md`](SECURITY.md) | Security policy, known limitations and resolved advisories |
| [DeepWiki](https://deepwiki.com/YmidOrtega/TitaniumBOE-Sim/1-overview) | Generated walkthrough of the codebase |

Interactive API docs while the server runs: Scalar at `/api/docs`, Swagger UI at `/api/swagger`, the OpenAPI
JSON at `/openapi`.

## License

MIT. See [LICENSE](LICENSE).

---

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/seal-dark.svg" />
  <img src="docs/img/seal-light.svg" alt="Seal: TitaniumBOE-Sim, handbuilt by Ymid, BOEv3 v1.1.30, BOEv2 v2.11.90, since 2025. Its serial number is the 73 bytes of the Logout Response the server sends last: B0 E3 47 00 F7 01, reason U, User requested" width="880" />
</picture>

<sub>The serial number is the last thing the server says to you: the Logout Response it sends after your
Logout Request, byte for byte, pinned by
[`V3ConnectionHandlerTest`](src/test/java/com/boe/simulator/server/connection/V3ConnectionHandlerTest.java).
Each tick of the ring is one of its 73 bytes. By [Ymid Ortega](https://github.com/YmidOrtega).</sub>
