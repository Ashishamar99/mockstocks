# MockStocks

A real-time stock-tick proof of concept: a mock exchange emits ~1,000 ticks per second across 1,000 symbols.
Users register, build a watchlist (up to 100 symbols) and see live prices over a WebSocket.

- Design, APIs and the scalability write-up: [docs/DESIGN.md](docs/DESIGN.md)
- `server/`: Maven multi-module backend (Java 25, Spring Boot 4.2.1, Spring Cloud 2026.0.1)
- `client/web-client/`: Spring Boot app serving the browser UI (plain HTML/JS), built and run on its own

> **Status:** working: the tick pipeline (exchange-simulator → ingest-service → Kafka `ticks`),
> market-data-service (Redis latest prices, Postgres history, symbols and prices APIs) and
> user-service (register, login with JWT, watchlist, `watchlist-events`) and
> stream-gateway (client WebSocket: subscriptions, snapshots, merged fan-out, refresh notifications) and
> api-gateway (single entry point on :8080: JWT check, routing, health-checked WebSocket load balancing) and
> the browser UI (register/login, search, watchlist with live prices, refresh banner, auto-reconnect).
> Remaining: running every service in Docker Compose (step 8) and the load-tester (step 9).

## Using the app

Open http://localhost:8080, create an account (name, email, password) and you're logged in.

- **Search** tab: type 3+ characters to search the 1,000 symbols by symbol or name; **+ Watchlist** adds one.
- **Watchlist** tab: the same search on top, your watchlist below with live prices (green/red flash on each change),
  last update time and **Remove**. Up to 100 symbols.
- The pill in the top bar shows the live connection: **Live**, **Reconnecting…** (automatic, with backoff) or **Offline**.
- Change the watchlist in another tab or device and this tab shows a **Refresh** banner.
- Error messages include a trace ID: `grep -r <traceId> logs/` finds the request in every service's log.

## See the tick pipeline

With the `infra` profile up, start `exchange-simulator` and `ingest-service`, then open Kafka UI
(http://localhost:8090) → Topics → `ticks`. About 1,000 messages/s arrive, keyed by symbol. Every 10 s ingest logs
`stats: received=… (1000/s) published=… gaps=… feedLagMs(…)`, and 1 tick in 1,000 is logged with its trace ID at
both the `received` and `published` steps.

## Try market-data-service

With the pipeline running, start `market-data-service` too. On :8083 directly, or through :8080 once api-gateway is built:

```bash
curl -s 'localhost:8083/api/symbols/search?q=jio'
```
```bash
curl -s 'localhost:8083/api/prices?symbols=JIO,BFK'
```

Each price carries `src`: `CACHE` (Redis) or `DB` (Postgres fallback, e.g. while Redis is down).

## Try user-service

```bash
curl -s -X POST localhost:8082/api/auth/register -H 'Content-Type: application/json' -d '{"name":"Ashish","email":"ash@example.com","password":"secret123"}'
```
```bash
TOKEN=$(curl -s -X POST localhost:8082/api/auth/login -H 'Content-Type: application/json' -d '{"email":"ash@example.com","password":"secret123"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')
```
```bash
curl -s -X POST localhost:8082/api/watchlist -H "Authorization: Bearer $TOKEN" -H 'X-Session-Id: tab-1' -H 'Content-Type: application/json' -d '{"symbol":"JIO"}'
```
```bash
curl -s localhost:8082/api/watchlist -H "Authorization: Bearer $TOKEN"
```

Each add or remove publishes a `watchlist-events` record (visible in Kafka UI).

## Try the stream-gateway WebSocket

With a token from user-service (above), connect to `ws://localhost:8084/ws/stream?token=$TOKEN&sid=tab-1`
(e.g. with `websocat`) and send:

```json
{"type":"subscribe","reqId":"r1","symbols":["JIO","BFK"]}
```

You get `subscribed`, a `snapshot` with the latest prices, then `ticks` frames every 50 ms. Adding a symbol through
the REST API from another tab (`X-Session-Id: tab-2`) sends this tab `{"type":"watchlist_changed",…}`.

## Services and ports

| Service | Port | Notes |
|---|---|---|
| api-gateway | **8080** | Open the app here: http://localhost:8080 |
| web-client | 8081 | Static UI, reached through api-gateway |
| user-service | 8082 | Register, login, watchlist |
| market-data-service | 8083 | Symbols, latest prices, tick history |
| stream-gateway | 8084, 8085 | Client WebSockets (2 instances) |
| ingest-service | 8086 | Exchange feed → Kafka |
| exchange-simulator | 8087 | WS feed at `/feed` |
| Kafka UI | **8090** | http://localhost:8090 |
| Kafka | 9092 | From the host; containers use `kafka:29092` |
| Postgres | 5432 | db/user/password: `mockstocks` |
| Redis | 6379 | |

## Prerequisites

- **JDK 25** and **Maven 3.9+**
- **Docker Desktop**, or **Podman with a compose provider**. Podman alone isn't enough: `podman compose` needs
  `docker-compose` or `podman-compose` on the PATH (for example `brew install docker-compose`). With Podman, use
  `podman compose` wherever this README says `docker compose`.

## Quick start: everything in containers

```bash
docker compose --profile all up -d --build
```

Then open http://localhost:8080 (the app) and http://localhost:8090 (Kafka UI).

Stop everything (add `-v` to also delete the Postgres data):

```bash
docker compose --profile all down
```

## Development: infra in containers, services from IntelliJ or Maven

1. Start Kafka, Kafka UI, Postgres and Redis. This also creates the Kafka topics `ticks` and `watchlist-events`:

   ```bash
   docker compose --profile infra up -d
   ```

2. Build the server modules:

   ```bash
   cd server && mvn clean install
   ```

3. Start the services, each in its own terminal from the repository root, or as IntelliJ run configurations
   with the working directory set to the repository root so logs land in `./logs`:

   ```bash
   mvn -f server/exchange-simulator spring-boot:run
   ```
   ```bash
   mvn -f server/ingest-service spring-boot:run
   ```
   ```bash
   mvn -f server/market-data-service spring-boot:run
   ```
   ```bash
   mvn -f server/user-service spring-boot:run
   ```
   ```bash
   INSTANCE_ID=sg-1 LOG_NAME=stream-gateway-1 mvn -f server/stream-gateway spring-boot:run
   ```
   ```bash
   SERVER_PORT=8085 INSTANCE_ID=sg-2 LOG_NAME=stream-gateway-2 mvn -f server/stream-gateway spring-boot:run
   ```
   ```bash
   mvn -f server/api-gateway spring-boot:run
   ```
   ```bash
   mvn -f client/web-client spring-boot:run
   ```

   Suggested start order: exchange-simulator, ingest, market-data, user, stream-gateways, api-gateway, web-client.
   The second stream-gateway is optional locally; the api-gateway balances across whichever instances are up.

Running a built jar directly? Add the JDK 25 flags that `spring-boot:run` and the Docker images already pass:

```bash
java --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow -jar server/ingest-service/target/ingest-service.jar
```

Every setting has a localhost default, overridable with environment variables
(`KAFKA_BOOTSTRAP`, `POSTGRES_HOST`, `REDIS_HOST`, `JWT_SECRET`, `SERVER_PORT`, `INSTANCE_ID`, …).

## Logs and tracing

Each service writes to the console and to `logs/<service>/<service>.log`. Every line carries
`[service,traceId,spanId]`:

```
2026-12-20T10:01:02.123+05:30  INFO [user-service,4bf92f3577b34da6a3ce929d0e0e4736,00f067aa0ba902b7] [user=…,sid=…] c.m.user.WatchlistService - Added JIO
```

REST responses return the trace ID in the `X-Trace-Id` header, and error bodies include it as well.
To follow one request across every service:

```bash
grep -r 4bf92f3577b34da6a3ce929d0e0e4736 logs/
```

Set `MOCKSTOCKS_LOG_LEVEL=DEBUG` to log every tick at every hop. Expect a very large volume.
Without it, only 1 tick in 1,000 (`TICK_SAMPLE_EVERY`) is logged along its whole path.

## Load test

```bash
java -jar server/load-tester/target/load-tester.jar --load-test.clients=10000 --load-test.symbols-per-client=100
```

(The load-tester is built in step 9 of DESIGN.md §14.)

## Troubleshooting

- **Port already in use:** another local Postgres, Redis or Kafka is running. Stop it, or change the host port in `docker-compose.yml`.
- **`podman compose` says "looking up compose provider failed":** install a provider (`brew install docker-compose`).
- **Services can't reach Kafka from the host:** use `localhost:9092`. `kafka:29092` only works inside the compose network.
- **Reset everything:** `docker compose --profile all down -v && rm -rf logs`
