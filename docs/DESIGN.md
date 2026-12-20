# MockStocks — System Design

Status: **Draft for review** · Owner: Ashish · Last updated: 2026-12-20

MockStocks is a proof of concept of a real-time stock-tick platform. A mock exchange
emits ~1,000 ticks per second across 1,000 symbols. Users log in through a web UI,
build a watchlist (max 100 symbols) and see live prices for those symbols, pushed over
a WebSocket.

---

## 1. Requirements

### Functional

| # | Requirement |
|---|---|
| F1 | Users register (name, email, password, all mandatory) and log in with email + password. |
| F2 | After login the app opens on a **Search** tab: a search bar that starts matching after 3 characters, over a list of 1,000 stock symbols. |
| F3 | A symbol can be added to the user's watchlist from search results. |
| F4 | A **Watchlist** tab shows the search bar on top and the watchlist below, with live prices. Symbols can be removed. |
| F5 | The watchlist is stored server-side, in the user service. |
| F6 | The app subscribes to its watchlist symbols over a WebSocket and renders the resulting stream of ticks. |
| F7 | The server ingests ticks from the exchange, drops ticks nobody subscribed to, and sends each client only the ticks it subscribed to. |
| F8 | When the watchlist changes on another device or tab, open sessions are told to refresh. |
| F9 | Every service logs with a trace ID and span ID, so one ID can be searched across all services. |

### Non-functional

| # | Requirement | Target |
|---|---|---|
| N1 | Ingest rate | 1,000 ticks/s (1,000 symbols, ~1 tick/s each on average) |
| N2 | Concurrent clients | 10,000, each subscribed to up to 100 symbols |
| N3 | Latency | "Real time": target p99 < 100 ms from the exchange timestamp to the WebSocket frame leaving the server |
| N4 | Horizontal scalability | Client-facing capacity grows by adding stream-gateway instances, with no coordination between them |
| N5 | Local run | Whole stack runs from a single `docker compose` file |

### Out of scope for the POC

Real exchange connectivity, orders and trading, refresh tokens and password reset,
charts and history views in the UI, TLS, multiple regions, and a central log store
(logs are searched with `grep`; see section 9).

---

## 2. Architecture overview

```
                       ┌───────────────────────────────┐
  web-client  ───────► │      Browser (HTML + JS)      │
  (serves UI)          │ login · search · watchlist    │
                       └──────┬──────────────────┬─────┘
                         REST │                  │ WebSocket
                              ▼                  ▼
                       ┌───────────────────────────────┐
                       │          api-gateway          │  :8080, single entry point
                       │ JWT check · trace ID · routes │
                       └──┬────────────┬────────────┬──┘
                          ▼            ▼            ▼  (load-balanced WS)
                ┌──────────────┐ ┌──────────────┐ ┌──────────────────┐
                │ user-service │ │ market-data- │ │ stream-gateway×2 │
                │ auth,        │ │ service      │ │ subs · filter ·  │
                │ watchlist    │ │ symbols,     │ │ fan-out · notify │
                └──┬────────┬──┘ │ prices, hist │ └──┬───────────▲───┘
                   │        │    └─┬────┬────▲──┘    │ snapshot  │
                   │        │      │    │    │       │ (miss)    │
                   ▼        │      │    ▼    │       ▼           │
              ┌──────────┐  │      │  ┌─────────────────┐        │
              │ Postgres │◄─┼──────┘  │      Redis      │        │
              │ users,   │  │ batched │ latest price /  │        │
              │ watchlist│  │ ticks   │ symbol          │        │
              │ ticks    │  │         └─────────────────┘        │
              └──────────┘  │ watchlist-     ▲ ticks             │ ticks +
                            │ events         │                   │ watchlist-events
                            ▼                │                   │
          ┌──────────────────────────────────┴───────────────────┴──┐
          │   Kafka (KRaft)   topics: ticks, watchlist-events       │ ◄── Kafka UI :8090
          └──────────────────────────▲──────────────────────────────┘
                                     │ ticks (key = symbol)
   exchange-simulator ──WS feed──► ingest-service
   (1k ticks/s)                    (streamer + sorter)

   load-tester ── 10k WebSocket clients ──► api-gateway (benchmark only)
```

Arrows into Redis: market-data-service writes the latest price on every tick; stream-gateway reads it for
snapshots when its in-memory copy misses. The "ticks" arrow rising from Kafka goes to market-data-service (it passes
behind the Redis box in this drawing); Redis itself never reads Kafka.

### Two independent paths

- **Live path (latency critical):**
  exchange-simulator → *WS feed* → ingest-service → Kafka `ticks` → stream-gateway → *WS* → api-gateway → browser.
  No database is on this path.
- **Side path (durability and snapshots):** Kafka `ticks` → market-data-service →
  Redis (latest price, updated on every tick) and Postgres (tick history, batched writes).

### Two WebSockets

| | Between | Purpose |
|---|---|---|
| WS #1, exchange feed | exchange-simulator (server) ← ingest-service (client) | Raw ticks, 1k/s |
| WS #2, client stream | browser ↔ api-gateway ↔ stream-gateway | Auth, subscribe/unsubscribe, snapshots, live ticks, watchlist notifications |

### Mapping to the original whiteboard design

| Whiteboard | Here |
|---|---|
| Exchange | `exchange-simulator` |
| Streamer and sorter | `ingest-service` |
| DB (Batch 1, Batch 2) | Postgres, written in batches by `market-data-service` |
| Cache (every 5 min, fetch from DB) | Redis, **updated on every tick** with the latest price only. The 5-min refresh is replaced because it would serve prices up to 5 minutes old. |
| Connection manager MS / producer service | `stream-gateway`. Subscriptions must live where the sockets live, so the two merge. |
| Client consumers | `web-client` and the browser |
| Logging master service | Dropped for the POC. Logs are linked by trace IDs instead (section 9). |
| "Capture where the source is" | Every price message carries `src`: `CACHE`, `DB` or `LIVE` |

---

## 3. Services

| Service | Port | Instances | Responsibility |
|---|---|---|---|
| `api-gateway` | 8080 | 1 | Single entry point for the UI, REST and WS. Validates JWTs, starts traces, routes, load-balances WS across stream-gateways. |
| `web-client` | 8081 | 1 | Spring Boot app serving static HTML/CSS/JS. Reached through the api-gateway (`/`), so the browser sees one origin and no CORS is needed. |
| `user-service` | 8082 | 1+ | Register and login (BCrypt, JWT), watchlist CRUD (max 100), publishes `watchlist-events`. |
| `market-data-service` | 8083 | 1+ | Symbol list, latest-price REST, consumes `ticks` → Redis and Postgres. |
| `stream-gateway` | 8084, 8085 | 2 (N) | Client WebSockets, subscription registry, filtering, merging, fan-out, watchlist-change notifications. |
| `ingest-service` | 8086 | 1 | Connects to the exchange WS feed, validates and orders ticks per symbol, publishes to `ticks`. |
| `exchange-simulator` | 8087 | 1 | WS server at `/feed` emitting 1k ticks/s (random walk). |
| `load-tester` | n/a | on demand | Simulates 10k WS clients and reports latency and throughput. Not part of `--profile all`. |
| Kafka (KRaft) | 9092 (host), 29092 (internal) | 1 | Event streams |
| Kafka UI | 8090 | 1 | Browse topics and messages |
| Postgres | 5432 | 1 | Users, watchlists, symbols, tick history |
| Redis | 6379 | 1 | Latest price per symbol |

### 3.1 exchange-simulator

- Loads the 1,000 symbols from the shared `symbols.csv`.
- Each symbol has a seed price and moves by a bounded random walk.
- Total rate is configurable (`exchange.ticks-per-second=1000`). Symbols are drawn with a mild
  skew so some are "hot" and some barely trade, which exercises the snapshot path.
- Per-symbol, strictly increasing `seq`, **seeded from the start time** (`seq = startupEpochMillis × 1000`, then +1 per tick).
  So after a simulator restart, `seq` keeps increasing, and none of the guards downstream (ingest `lastSeq`, the Redis Lua check,
  each session's `lastSentSeq`, the `(symbol, seq)` primary key) rejects the new ticks.
- Feed message (one JSON object per tick):
  `{"symbol":"JIO","price":130.05,"exchangeTs":1766212530123,"seq":48211}`
- No trace context. A real exchange wouldn't send ours, so traces start at ingest.

### 3.2 ingest-service ("streamer and sorter")

- WebSocket client to `ws://exchange-simulator:8087/feed`. Reconnects with exponential backoff and jitter.
- **Validation:** known symbol, price > 0, timestamp present. Bad ticks are logged at WARN and counted.
- **Ordering per symbol:** keeps `lastSeq[symbol]`. If `seq <= lastSeq`, the tick is a duplicate
  or out of order and is dropped (DEBUG log plus counter). A gap (`seq > lastSeq + 1`) is logged at WARN and accepted.
  After a feed reconnect, the first tick of each symbol is a **resync**, not a gap: ticks emitted while disconnected
  are gone, and a restarted exchange starts a new `seq` range. Gaps are only reported within one feed connection.
- The exchange feed gives each client a 10k-tick buffer; a client that falls further behind loses its oldest ticks, which
  ingest then reports as gaps.
- **Trace start:** creates a new trace per tick. The `traceId` goes into the tick payload (section 9.3).
  One tick in N (`tracing.tick-sample-every=1000`) is marked `sampled=true` and logged at INFO by every hop.
- Publishes to Kafka `ticks`, **key = symbol**, so each symbol's ticks stay in order within its partition.
  Producer: `acks=1`, `linger.ms=1`, `compression.type=lz4`.
- **Too-old ticks are dropped** (`ingest.max-tick-age-ms=5000`, counted as `tooOld`): if the pipeline falls behind
  (e.g. Kafka down), it never publishes minutes-old prices as live. Kafka sends fail after 200 ms (`max.block.ms`)
  instead of blocking. Measured: Kafka stopped for 15 s → ~26k stale ticks dropped, feed lag back to 0 ms within
  ~20 s of Kafka returning.
- Scaling: one instance owns the feed connection. Sharding is covered in section 10.

### 3.3 market-data-service

- **Consumer** of `ticks`, group `market-data` (shared, so partitions are spread across instances). Batch listener.
  - **Redis:** pipelined write per batch, `HSET price:{symbol} p ts seq`. Only written if the new `seq` is greater than the stored one (Lua script), so the latest price never goes backwards.
  - **Postgres:** JDBC batch insert into `market.ticks` with `ON CONFLICT (symbol, seq) DO NOTHING`, flushed every 500 rows or 1 s.
    Kafka delivers at least once, so a redelivered record must not fail the batch. These are the whiteboard's "Batch 1, Batch 2".
  - Postgres write failures are logged and retried with backoff. They never block the Redis update.
- **REST (behind api-gateway):**
  - `GET /api/symbols`: the full list (1k rows, ~40 KB, `Cache-Control: max-age=3600`).
  - `GET /api/symbols/search?q=jio&limit=20`: server-side search (min 3 characters). Available, but the UI searches locally.
  - `GET /api/prices?symbols=JIO,TCS`: latest prices. Redis first, Postgres fallback; each row carries `src`.
- **Internal:** `GET /internal/prices?symbols=...`, used by the stream-gateway as its last fallback (section 6.2).

### 3.4 user-service

- `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/users/me`.
- Passwords hashed with BCrypt. Email is unique and case-insensitive.
- Issues JWTs (HS256, shared secret `JWT_SECRET`, 60 min expiry). Claims: `sub=userId`, `email`, `name`.
- Watchlist: `GET/POST/DELETE /api/watchlist`, capped at 100 per user, symbol checked against the symbol table.
- Verifies `Authorization: Bearer <jwt>` on every request except `/api/auth/**` (it does not trust `X-User-Id`).
- Login is timing-safe: an unknown email is compared against a dummy BCrypt hash, and both failures return the same 401.
  Emails are stored lower-cased and logged masked (`a***@example.com`).
- Adding to the watchlist locks the user row (`SELECT … FOR UPDATE`), so concurrent adds can't exceed 100.
- After each successful watchlist change, publishes to `watchlist-events` (key = userId) **after the DB commit**
  (`@TransactionalEventListener(AFTER_COMMIT)`), so a rolled-back change is never announced. The outbox pattern is noted in section 10.

### 3.5 stream-gateway (connection manager)

- Spring WebFlux, reactive WebSocket on Netty: `GET /ws/stream?token=<jwt>&sid=<tabSessionId>`.
- Validates the JWT at the handshake and binds `userId` and `sid` to the session. A bad token gets an `error` message,
  then close 1008. The connection's trace continues the handshake's `traceparent` (from the api-gateway); each client
  message gets its own span in that trace.
- Data structures, in memory per instance:
  - `symbol → Set<Session>`: subscriptions, looked up for every tick.
  - `session → Set<symbol>`: used on unsubscribe and disconnect, max 100.
  - `userId → Set<Session>`: used for watchlist notifications.
  - `symbol → LastTick`: in-memory latest price, the first snapshot source.
- **Kafka consumer** of `ticks` and `watchlist-events` with a **new group on every start**
  (`stream-gateway-${INSTANCE_ID}-<random>`), `auto.offset.reset=latest`, no offset commits. Every instance sees every
  message, which is required because any instance may hold a subscriber for any symbol.
  A fixed group per instance was tried and rejected: after a crash the dead member stays in the group until the 45 s
  session timeout, and the restarted instance gets no partitions (so its clients get no ticks) until then.
  Groups without committed offsets are removed by Kafka once empty.
- **Shutdown order:** stop accepting new WebSockets (refused with 1001) → close existing sessions with 1001 → stop Kafka →
  stop the web server. `/actuator/health` includes readiness, so it reports `OUT_OF_SERVICE` from the start of shutdown
  and the api-gateway's load balancer stops routing there at its next check.
- Per tick: look up subscribers. **0 subscribers → drop** (counter `ticks.dropped.nosubs`).
  Otherwise write the tick into each session's pending buffer (section 7).
- Per `watchlist-events` record: for each session of that user, **except** the one whose `sid == originSessionId`,
  send `watchlist_changed`.

### 3.6 api-gateway

- Spring Cloud Gateway (reactive).
- Routes:

  | Path | Target |
  |---|---|
  | `/api/auth/**`, `/api/users/**`, `/api/watchlist/**` | user-service |
  | `/api/symbols/**`, `/api/prices/**` | market-data-service |
  | `/ws/stream` | `lb://stream-gateway` (WebSocket) |
  | `/**` | web-client (static UI) |

- `lb:ws://stream-gateway` uses Spring Cloud LoadBalancer with a **static instance list**
  (`spring.cloud.discovery.client.simple.instances.stream-gateway[*].uri`), round-robin over the instances whose
  `/actuator/health` is UP. No service registry is needed. Health is polled **in the background every 2 s** by
  `lb/HealthyInstancesSupplier`, which logs each instance going UP/DOWN. (Spring Cloud's own health-check supplier
  was tried and replaced: it only checks while a request is subscribed, so with caching off every connection took the
  first partial result, which sent bursts to a single instance or returned 503.) A stopping instance reports DOWN at
  once and closes its clients with 1001; a restarted one rejoins when its tick feed is assigned.
- `/internal/**` returns 404 at the gateway (service-to-service only).
- JWT check on everything except `/api/auth/**`, static UI files and `/actuator/health`. For WS the token comes from
  the `token` query parameter. It **removes any `X-User-Id` header the client sent**, then on success adds its own `X-User-Id`
  for the downstream services, which trust it.
- The api-gateway also forwards the `Authorization` header unchanged. **user-service verifies the JWT itself** and
  ignores `X-User-Id`, so a forged header gets a 401 even when user-service is reached directly (e.g. in `infra` mode).
- Only the api-gateway (8080) and Kafka UI (8090) publish ports in the `all` profile; other services are reachable only
  inside the compose network. market-data-service has no auth of its own; in `infra` mode its port is open on the host.
- Starts the trace for every inbound request and returns `X-Trace-Id` on every response.
- `/internal/**` paths are **not** routed.
- Access logs redact the `token` query parameter.

### 3.7 web-client and browser UI

- Spring Boot serving `index.html`, `app.js`, `styles.css`. Plain JS, no build step.
- **Login and register screens.** The token is kept in `sessionStorage`. On 401 the app goes back to login.
- **Tab session ID:** each browser tab generates `sid = crypto.randomUUID()` once. It is sent as the `X-Session-Id` header
  on every REST call and as `?sid=` on the WebSocket, so a tab never gets "refresh" notifications for its own changes.
- **Search tab:** fetches `/api/symbols` once and searches locally (≥3 characters, 150 ms debounce; prefix matches
  on symbol first, then substring matches on symbol or name; top 20). Each row has a "+ Watchlist" button.
- **Watchlist tab:** search bar on top, table below (symbol, name, price, time of last update, ▲/▼ flash, remove).
  - On load: `GET /api/watchlist`, then open the WS and `subscribe` to those symbols.
  - Add or remove: REST call first, then `subscribe` or `unsubscribe` over the WS.
  - On `watchlist_changed`: a banner reading "Your watchlist was changed elsewhere", with a **Refresh** button.
- **Reconnects:** exponential backoff (0.5 s → 10 s, with jitter), then re-subscribe to the whole watchlist.
- **Dead connections:** the app sends `ping` every 30 s and expects `pong` within 10 s; otherwise it drops the socket and
  reconnects, so a half-dead connection can't look "Live" for long. An expired token stops reconnects and returns to login.
- **Caching:** static files are served with `Cache-Control: no-cache` plus an ETag (304 when unchanged), so a deploy is
  picked up on the next page load. Files from a Spring Boot jar otherwise carry `Last-Modified: 1980` and no
  `Cache-Control`, which browsers cache for months.

---

## 4. Kafka topics

| Topic | Key | Partitions (POC) | Producer | Consumers | Retention |
|---|---|---|---|---|---|
| `ticks` | symbol | 12 | ingest-service | market-data (shared group), stream-gateway (one group per instance) | 1 h |
| `watchlist-events` | userId | 3 | user-service | stream-gateway (one group per instance) | 24 h |

Replication factor is 1 in the POC (single broker), 3 in production.

`ticks` value:
```json
{"symbol":"JIO","price":130.05,"exchangeTs":1766212530123,"seq":48211,
 "ingestTs":1766212530125,"traceId":"4bf92f3577b34da6a3ce929d0e0e4736","sampled":false}
```

`watchlist-events` value:
```json
{"eventId":"…uuid…","userId":"…uuid…","symbol":"JIO","action":"ADDED",
 "originSessionId":"…tab sid…","ts":1766212530200,"traceId":"…"}
```

---

## 5. REST API (all paths through api-gateway on :8080)

| Method and path | Auth | Request | Response |
|---|---|---|---|
| `POST /api/auth/register` | no | `{name, email, password}` | `201 {userId, name, email}` · `409` email exists · `400` validation |
| `POST /api/auth/login` | no | `{email, password}` | `200 {token, expiresIn, user:{userId,name,email}}` · `401` |
| `GET /api/users/me` | yes | — | `200 {userId, name, email}` |
| `GET /api/watchlist` | yes | — | `200 [{symbol, name, addedAt}]` |
| `POST /api/watchlist` | yes | `{symbol}` | `201` · `404` unknown symbol · `409` already added · `422` limit of 100 reached |
| `DELETE /api/watchlist/{symbol}` | yes | — | `204` · `404` |
| `GET /api/symbols` | yes | — | `200 [{symbol, name}]` |
| `GET /api/symbols/search?q=&limit=` | yes | — | `200 [{symbol, name}]` · `400` if `q` < 3 chars |
| `GET /api/prices?symbols=A,B` | yes | — | `200 [{symbol, price, ts, seq, src}]` |

Validation: name 1–100 characters, valid email, password 8–72 characters (BCrypt's limit).

Error body (all services):
```json
{"timestamp":"…","status":409,"error":"Conflict","message":"Symbol already in watchlist",
 "path":"/api/watchlist","traceId":"4bf92f3577b34da6a3ce929d0e0e4736"}
```

---

## 6. WebSocket protocol (client ↔ stream-gateway)

Endpoint: `ws://localhost:8080/ws/stream?token=<jwt>&sid=<tabSessionId>`

### 6.1 Messages

Client → server:
```json
{"type":"subscribe",   "reqId":"r1", "symbols":["JIO","TCS"]}
{"type":"unsubscribe", "reqId":"r2", "symbols":["TCS"]}
{"type":"ping"}
```

Server → client:
```json
{"type":"subscribed", "reqId":"r1", "symbols":["JIO","TCS"], "traceId":"…"}
{"type":"snapshot",   "data":[{"s":"JIO","p":130.05,"ts":1766212530123,"q":48211,"src":"CACHE"}]}
{"type":"ticks",      "data":[{"s":"JIO","p":130.10,"ts":1766212531001,"q":48212,"src":"LIVE"},
                              {"s":"TCS","p":4012.5,"ts":1766212531003,"q":90233,"src":"LIVE"}]}
{"type":"watchlist_changed", "action":"ADDED", "symbol":"INFY"}
{"type":"error", "reqId":"r1", "code":"SUB_LIMIT", "message":"Max 100 symbols per connection", "traceId":"…"}
{"type":"pong"}
```

- Field names in `ticks` are short because they are the bulk of the traffic.
- Error codes: `SUB_LIMIT`, `UNKNOWN_SYMBOL`, `BAD_REQUEST`, `UNAUTHORIZED`.
- Close codes: `1008` bad or expired token, `1013` slow consumer, `1001` server shutting down. The client reconnects on `1001` and `1013`.
- Heartbeat: server WS ping every 30 s. A session idle for 90 s is closed.
- Token expiry: the stream-gateway closes the socket with `1008` when the JWT expires (60 min). The UI sends the user back
  to login; after logging in, the watchlist re-subscribes.

### 6.2 Snapshot on subscribe

For each newly subscribed symbol, the stream-gateway looks up a starting price in this order:

1. Its in-memory `symbol → LastTick` → `src=CACHE`
2. Redis `price:{symbol}` (pipelined across all missed symbols) → `src=CACHE`
3. market-data-service `GET /internal/prices` (Postgres) → `src=DB`
4. Nothing found → no snapshot; the first live tick fills the row.

**Snapshot and live ordering:** each session keeps `lastSentSeq[symbol]`. A snapshot or tick whose `seq`
is not greater than the last one sent is dropped. That stops a slower Redis snapshot from overwriting a live tick
that already arrived.

---

## 7. Fan-out, merging and slow consumers

- **Per-session pending buffer:** `ConcurrentHashMap<symbol, Tick>`. A newer tick for the same symbol **replaces**
  the pending one (merging), so the buffer is bounded at ≤100 entries per session whatever the tick rate.
- **Flush loop:** every `stream.flush-interval-ms=50`, each session with pending ticks gets **one** `ticks` frame.
  This caps frames at 20/s per session and groups many ticks into one frame.
- **Back-pressure:** if a session's previous frame hasn't finished sending when the next flush comes, that flush is skipped;
  the buffer keeps merging in the meantime. If it stays behind for `stream.slow-consumer-flushes=100` flushes in a row
  (~5 s), the session is closed with `1013` and logged at WARN with its sid and userId.
- **Isolation:** flushing runs on a bounded scheduler, separate from the Kafka consumer thread. A slow client never stalls the consumer.

---

## 8. Data model (Postgres, one database, one schema per service)

```sql
-- schema: users  (owned by user-service, Flyway)
CREATE TABLE users.users (
  id            UUID PRIMARY KEY,
  name          VARCHAR(100) NOT NULL,
  email         VARCHAR(255) NOT NULL,
  password_hash VARCHAR(100) NOT NULL,
  created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_users_email ON users.users (lower(email));

CREATE TABLE users.watchlist (
  user_id  UUID        NOT NULL REFERENCES users.users(id) ON DELETE CASCADE,
  symbol   VARCHAR(16) NOT NULL,
  added_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, symbol)
);
-- the 100-per-user limit is enforced in the service, inside the insert transaction

-- schema: market  (owned by market-data-service, Flyway)
CREATE TABLE market.symbols (
  symbol VARCHAR(16)  PRIMARY KEY,
  name   VARCHAR(128) NOT NULL
);
CREATE TABLE market.ticks (
  symbol      VARCHAR(16)   NOT NULL,
  seq         BIGINT        NOT NULL,
  price       NUMERIC(14,4) NOT NULL,
  exchange_ts TIMESTAMPTZ   NOT NULL,
  PRIMARY KEY (symbol, seq)
);
```

- The user-service checks symbols against `symbols.csv`, which is shipped in the `common` module. It never reads the `market` schema.
- Volume: 1k ticks/s ≈ 86 M rows/day. For the POC a cleanup job deletes ticks older than 24 h.
  In production: time-partitioned tables or TimescaleDB with compression.
- Redis: `price:{symbol}` → hash `{p, ts, seq}`. ~1k keys, no TTL.

---

## 9. Logging and tracing

### 9.1 Stack

SLF4J and Logback in every service, with **Micrometer Tracing (Brave bridge)** for trace and span IDs. Nothing is exported
to Zipkin; the IDs exist to connect log lines.

### 9.2 IDs

- **Trace ID:** 128-bit random, written as 32 lowercase hex characters. This is the same 128 bits as a UUID without hyphens,
  and is the W3C `traceparent` format. It is created at the **api-gateway** for every REST request and WS handshake,
  and at the **ingest-service** for every tick.
- **Span ID:** 64-bit, one per hop and operation.
- **MDC fields on every line, where known:** `traceId`, `spanId`, `userId`, `sid`, `symbol`.

### 9.3 Propagation

| Hop | How |
|---|---|
| Browser → api-gateway | New trace. `X-Trace-Id` is returned in the response and included in error bodies. |
| api-gateway → services (HTTP) | Automatic `traceparent` header (Micrometer observation on WebClient and RestClient) |
| user-service → Kafka `watchlist-events` → stream-gateway | Kafka observation enabled (`spring.kafka.template.observation-enabled=true`, `spring.kafka.listener.observation-enabled=true`) **and** `traceId` in the payload |
| ingest → Kafka `ticks` → market-data and stream-gateway | `traceId` and `sampled` **in the payload**. These are batch listeners, where per-record observation doesn't apply, so the consumer puts the payload's `traceId` into the MDC itself while handling that record. |
| stream-gateway ↔ browser (WS) | No headers per message. A trace is started at the handshake (connection), and a new span per `subscribe`/`unsubscribe`, whose `traceId` is echoed in `subscribed` and `error` messages. |
| exchange → ingest (WS) | None; the trace starts at ingest. |

Reactive services (api-gateway, stream-gateway) enable `Hooks.enableAutomaticContextPropagation()` so the MDC survives thread switches.

### 9.4 What gets logged

| Level | Events |
|---|---|
| INFO | Startup config summary; register and login (never passwords or tokens); watchlist add and remove; WS connect, disconnect (with reason) and subscribe/unsubscribe; snapshot source chosen per request; **sampled ticks** (1 in 1,000) at each hop; periodic 10 s stats line (ticks in, dropped, sent, sessions, flush lag) |
| WARN | Invalid or out-of-order ticks (rate-limited), gaps in `seq`, slow-consumer disconnects, retries, Redis or DB fallbacks |
| ERROR | Unhandled exceptions, failed Kafka sends, DB write failures |
| DEBUG | Every tick at every hop. Off by default; at 1M deliveries/s it would swamp the disk. |

### 9.5 Format and searching

```
2026-12-20T10:01:02.123Z INFO  [user-service,4bf92f3577b34da6a3ce929d0e0e4736,00f067aa0ba902b7] [user=…,sid=…] c.m.user.WatchlistService - Added JIO to watchlist (size=12)
```

- Console output, plus a rolling file at `logs/<service>/<service>.log` (100 MB × 5). Scaled services set `LOG_NAME`
  so each instance has its own file (`logs/stream-gateway/stream-gateway-1.log`, `…-2.log`).
- api-gateway writes one access-log line per request (logger `access`): method, path with `token` redacted, status, time.
- In compose, `./logs` is mounted into every container, so one command finds a request across all services:

```bash
grep -r 4bf92f3577b34da6a3ce929d0e0e4736 logs/
```

---

## 10. Scalability

### 10.1 Where the load is

Ingest is small: 1,000 ticks/s × ~150 bytes ≈ 150 KB/s. **The load is the fan-out.**

| Quantity | Value |
|---|---|
| Subscriptions | 10,000 clients × 100 symbols = **1,000,000** |
| Average subscribers per symbol | 1M / 1,000 symbols = **1,000** |
| Deliveries before merging | 1,000 ticks/s × 1,000 subscribers = **~1,000,000 tick-deliveries/s** |
| Frames after 50 ms batching | ≤ 20 frames/s per session × 10k = **≤ 200,000 frames/s** (each carrying ~5 ticks on average) |
| Outbound bandwidth | ~1M ticks × ~55 bytes ≈ **55 MB/s (~440 Mbit/s)** across the cluster, before `permessage-deflate` |
| Memory per session | ~100 subscriptions + ≤100 pending ticks + Netty buffers ≈ 20–50 KB → 10k sessions ≈ **0.5 GB** across the cluster |

Batching turns about 1M small sends per second into about 200k larger ones. That is the main CPU saving, because cost
per frame (syscalls, WS framing) dominates cost per byte.

### 10.2 How each tier scales

| Tier | Strategy | Limit / next step |
|---|---|---|
| stream-gateway | **Horizontal, no shared state.** Each instance reads the full `ticks` stream (cheap) and filters locally. Adding an instance adds connection capacity with no coordination. Planned ~2.5–5k connections per instance (4 instances for 10k with headroom). | Once ingest grows to the point where every instance reading everything is too expensive, partition instances by symbol range and route subscriptions accordingly. |
| api-gateway | Stateless; add replicas behind an L4 load balancer. | In production the WS traffic skips the L7 gateway: an L4 load balancer goes straight to the stream-gateways, removing a hop and a copy. |
| Kafka | Partitions keyed by symbol keep per-symbol order; add partitions and brokers. | 1k msg/s is about 0.1% of a single broker's capacity. |
| ingest-service | One feed connection per instance. Scale by sharding symbols across feed connections (one ingest per shard) or active/passive with a leader lock. | Single point of failure in the POC. |
| market-data-service | Shared consumer group: up to 12 consumers (one per partition). Batched writes. | Postgres write rate: move to partitioned tables or TimescaleDB, or downsample to 1 s bars. |
| user-service | Stateless REST; add replicas. JWT means no session store. | Postgres read replicas if reads grow. |
| Redis | ~1k keys; trivial load. | Replica and Sentinel for availability. |

### 10.3 Latency budget (target p99 < 100 ms)

| Hop | Expected |
|---|---|
| exchange → ingest (WS, local) | < 2 ms |
| ingest → Kafka → consumer (`linger.ms=1`) | 2–10 ms |
| Waiting in the merge buffer | 0–50 ms (half the flush interval on average) |
| Gateway → client socket | < 5 ms (local) |

The flush interval is the main setting that trades latency for throughput: 20 ms means lower latency and more frames, 100 ms the opposite.

### 10.4 Failure behavior

| Failure | Effect | Recovery |
|---|---|---|
| A stream-gateway instance dies | Its clients disconnect | Clients reconnect with backoff to another instance and re-subscribe; snapshot comes from Redis |
| Redis down | Snapshots fall back to in-memory, then Postgres | Live path unaffected |
| Postgres down | History writes are retried, then dropped with ERROR logs; login and watchlist unavailable | Live ticks for connected users continue |
| Kafka down | Live path stops | ingest drops ticks older than 5 s instead of queueing; after recovery it publishes fresh ticks only. Gateways resume at the latest offset. Infra containers restart automatically (`restart: unless-stopped`). |
| ingest down | No new ticks | Restart; reconnects to the feed. Ordering state rebuilds from the next ticks. |
| Lost `watchlist-events` record | A stale tab isn't told to refresh | Acceptable for the POC. Production: transactional outbox in user-service. |

### 10.5 Designed capacity vs what a laptop will show

The numbers above are the **design's** capacity, sized for N4 in a real deployment.
The load-tester runs everything on one machine, so the generator, the gateways and Kafka compete for the
same CPU. The expected local outcome is to validate correctness and latency at 10k connections with a reduced
subscription mix, and report the measured throughput honestly. Full 1M deliveries/s needs the gateways and the load
generator on separate hosts.

### 10.6 Measured so far (one laptop, single stream-gateway instance)

| Scenario | Result |
|---|---|
| 1k ticks/s, client on 100 symbols | p50 30 ms, p99 54 ms (exchange timestamp → client), ~4.4 ticks per frame, 0 out of order |
| 20k ticks/s (20× the requirement), client on 100 symbols | p50 23 ms, p99 54 ms, ~43 ticks per frame (merging), 0 out of order |
| Client that stops reading, at 20k ticks/s | Detected once socket buffers filled (~20 s); 99 skipped flushes, then closed with 1013. A healthy client alongside was unaffected. |
| Snapshot sources | Memory when warm; Redis after a gateway restart; Postgres via market-data with Redis down |
| Through api-gateway, 4 clients × 100 symbols | Split 2/2 across two stream-gateways; p50 31 ms, p99 55 ms (vs 54 ms direct: the extra hop costs ~1 ms) |
| One stream-gateway stopped (browser connected) | Browser reconnected to the other instance with a fresh snapshot 0.45 s after the 1001 close. A dying instance now refuses new WebSockets (1001), and health includes readiness and tick-partition assignment, so it leaves rotation at once. |
| Load-tester, all in containers: 100 clients × 100 stocks, 30 s | 0 connection failures; ~8,500 ticks/s delivered, split ~50/50 across two stream-gateways; steady-state p50 30 ms, p99 52–59 ms; one 5 s window during warm-up reached p99 362 ms (overall p99 194 ms) |
| stream-gateway hard-killed and restarted | Gets its tick partitions within seconds (fresh consumer group per start); reports DOWN until then, so no clients are routed to it while it has no data. |

At 1k ticks/s a stalled client only produces ~4 KB/s, so it can take minutes to fill OS socket buffers before the
server sees it as slow. Memory per stalled client is bounded meanwhile by the socket buffers and Netty's write buffer.
The full 10k-client target is not run on a laptop: the load generator, both gateways, Kafka and the rest would share
4 CPUs and 4 GB. The design numbers in §10.1–10.2 are what the architecture is sized for; the load-tester
(`server/load-tester`) is the tool to measure them on separate hosts.

**Local sizing:** every JVM runs with heap at 50% of its container limit, Serial GC and capped metaspace, code cache
and direct memory (`server/Dockerfile`); Kafka has a 384 MB heap. The whole stack then uses ~2.6 GB. Run it in a
**6 GB VM**: in a 4 GB VM it used ~3.3 GB before this trimming, the VM ran out of memory and the kernel killed Kafka
six times in a row (which also left Kafka UI unable to list topics). Measured fresh run in 6 GB: all containers
healthy 52 s after `up`, ~2.5 GB of the VM still free.

### 10.6 load-tester

- Separate Maven module and CLI (`java -jar load-tester.jar --load-test.clients=100 --load-test.symbols-per-client=100 --load-test.ramp-seconds=10 --load-test.duration-seconds=30`).
- Setup: registers (or reuses) one test account and logs in; all clients share its token (JWTs are stateless).
- Each client opens a WS through the api-gateway, subscribes to K random symbols, and records
  `receiveTime − exchangeTs` per tick (same host clock).
- Reports p50/p95/p99/max latency, ticks/s received, open connections, connect failures and server closes every 5 s, and a summary.

---

## 11. Technology

| Concern | Choice |
|---|---|
| Language | **Java 25** (installed locally; LTS) |
| Framework | **Spring Boot 4.2.1** with **Spring Cloud 2026.0.1** (that release train is built on Boot 4.2.1). Pinned in `server/pom.xml`. |
| Build | Maven multi-module (Maven 3.10 installed) |
| api-gateway | Spring Cloud Gateway (reactive) + Spring Cloud LoadBalancer (static instances) |
| stream-gateway | Spring WebFlux reactive WebSocket on Reactor Netty |
| Other services | Spring MVC on virtual threads (`spring.threads.virtual.enabled=true`) |
| Security | Spring Security, BCrypt, JWT (HS256) via `spring-security-oauth2-jose` |
| Persistence | Spring Data JPA (users), JdbcTemplate batch inserts (ticks), Flyway |
| Kafka | Spring for Apache Kafka; Apache Kafka in KRaft mode |
| Redis | Spring Data Redis (Lettuce) |
| Tracing | Micrometer Tracing + Brave bridge |
| UI | Plain HTML, CSS and JS served by Spring Boot |
| Containers | Docker Compose file; also runs with Podman (`podman compose`) |

---

## 12. Repository layout

```
mockstocks/
├── README.md                    # prerequisites, quick start, run modes, testing, troubleshooting
├── docker-compose.yml
├── docs/DESIGN.md               # this document
├── logs/                        # mounted log output (git-ignored)
├── server/                      # Maven parent (packaging pom)
│   ├── pom.xml
│   ├── common/                  # DTOs (Tick, WatchlistEvent, WS messages), symbols.csv, JWT util, logback-spring.xml, tracing helpers
│   ├── exchange-simulator/
│   ├── ingest-service/
│   ├── market-data-service/
│   ├── user-service/
│   ├── stream-gateway/
│   ├── api-gateway/
│   └── load-tester/
└── client/
    └── web-client/              # Spring Boot + src/main/resources/static/{index.html,app.js,styles.css}
```

The client is a separate Maven project that depends on nothing in `server/`, so the two halves stay independent, as the "2 repos" requirement asked.

---

## 13. Running (summary; full steps in README)

| Command | Brings up |
|---|---|
| `docker compose --profile infra up -d` | Kafka, Kafka UI, Postgres, Redis. Services then run from IntelliJ or `mvn spring-boot:run`. |
| `docker compose --profile all up -d --build` | Infra plus every service (2× stream-gateway). Open http://localhost:8080 |

In compose, infra containers carry both profiles (`[infra, all]`); app services carry `[all]`.
Each app service has a multi-stage Dockerfile (Maven build, then a JRE 25 runtime image).

Prerequisites: JDK 25, Maven 3.9+, and **Docker Desktop, or Podman with a compose provider** (`docker-compose` or
`podman-compose` on the PATH).

---

## 14. Build plan

1. Scaffold: Maven parent, `common`, compose with infra, Flyway schemas, symbols list, shared Logback and tracing config.
2. Tick pipeline: exchange-simulator → ingest-service → Kafka `ticks` (checked in Kafka UI).
3. market-data-service: Redis and Postgres writes, symbols and prices REST.
4. user-service: auth, watchlist, `watchlist-events`.
5. stream-gateway: WS protocol, subscriptions, snapshots, merging, notifications.
6. api-gateway: routing, JWT, WS load balancing, trace origin.
7. web-client: login, register, search, watchlist, live updates, refresh banner.
8. Compose `--profile all`, Dockerfiles, README.
9. load-tester and a recorded result.

---

## 15. Open questions

1. ~~Symbol list~~ — decided: 1,000 real company names (US, India/NSE, Europe, Asia and others) with mock prices,
   in `common/src/main/resources/symbols.csv`; Flyway `V3__real_company_symbols.sql` loads them.
2. **JWT expiry:** 60 min with re-login is the assumption. Is that fine for the POC?
3. **Price display:** show change vs the first price seen in the session, or only the last price with a ▲/▼ flash? (Only the flash is assumed.)
4. **Latency target and flush interval:** the p99 < 100 ms target (N3) and the 50 ms flush interval are proposals, not agreed numbers.
   Confirm them, or give a stricter target (e.g. 20 ms flush for lower latency, at more frames/s).
5. **WS token in the query string:** chosen so the api-gateway can check it at the handshake. The token is redacted from logs.
   The alternative (auth in the first WS message) keeps it out of URLs but means only the stream-gateway can check it.
