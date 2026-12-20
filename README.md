# MockStocks

A real-time stock-tick proof of concept. A mock exchange emits ~1,000 ticks per second across 1,000 stocks
(real company names, mock prices). Users register, build a watchlist of up to 100 stocks and see live prices,
pushed over a WebSocket.

- Design, APIs and the scalability write-up: [docs/DESIGN.md](docs/DESIGN.md)
- `server/`: Maven multi-module backend (Java 25, Spring Boot 4.2.1, Spring Cloud 2026.0.1)
- `client/web-client/`: Spring Boot app serving the browser UI (plain HTML/JS), built and run on its own

## Test login

A test account is created automatically on first start (Flyway migration
`server/user-service/src/main/resources/db/migration/V2__seed_test_user.sql`):

| Email | Password |
|---|---|
| `test.user@example.com` | `mockstocks-test-1` |

It comes with a starter watchlist (AAPL, NVDA, GOOGL, MSFT, AMZN, JIO, RELIANCE, TCS), so live prices show right after
logging in at http://localhost:8080. You can also register your own account from the login page.
This account is for local development and demos only: remove the migration or change the password before any shared
or public deployment.

## Prerequisites

- **Docker Desktop**, or **Podman with a compose provider** (`brew install docker-compose`; then use
  `podman compose` wherever this README says `docker compose`).
- Give the Docker/Podman VM **6 GB RAM** (Podman: `podman machine stop`, `podman machine set --memory 6144`,
  `podman machine start`). The stack uses ~2.6 GB and rebuilding images while it runs needs ~1 GB more. In a 4 GB VM
  the kernel ran out of memory and kept killing Kafka, which also left Kafka UI stuck loading.
- For local development only: **JDK 25** and **Maven 3.9+**.

## Quick start: everything in containers

Run compose commands **from the repository root** (the folder with `docker-compose.yml`), or point at the file with
`-f`, e.g. `docker compose -f /path/to/mockstocks/docker-compose.yml …`. Otherwise compose reports
"no configuration file provided".

```bash
docker compose --profile all up -d --build
```

The first build takes ~2 minutes (Maven runs once for all services; the other images reuse that layer).
About a minute later every service reports healthy (52 s on a fresh run):

```bash
docker compose --profile all ps
```

Then open **http://localhost:8080** (the app) and http://localhost:8090 (Kafka UI).

After changing code, rebuild and restart just that service, e.g.:

```bash
docker compose --profile all up -d --build user-service
```

Stop everything, keeping the containers (fast restart with `up -d`):

```bash
docker compose --profile all stop
```

Stop and remove the containers (add `-v` to also delete the Postgres data, i.e. users and watchlists; the test account
is recreated on the next start):

```bash
docker compose --profile all down
```

The UI needs the whole backend: login goes to user-service, the stock list to market-data-service, live prices
through stream-gateway, ingest-service and exchange-simulator, all behind api-gateway. Starting only
`web-client` and `exchange-simulator` shows the login page, but nothing behind it works, so use `--profile all`.

## Using the app

Create an account (name, email, password) and you're logged in.

- **Search** tab: with nothing typed it lists **all 1,000 stocks**, A–Z with a letter filter, so you can see
  everything you can add. Each row shows the **current price** (refreshed every 5 s; live for watchlist stocks).
  The list loads lazily: scroll to the end for the next batch; the **Load 10 / 20 / 30** buttons at the bottom right set
  the batch size. Type 3+ characters to search by symbol or company name ("google" finds GOOGL).
  **+ Watchlist** adds a stock.
- **Watchlist** tab: the same search on top, your watchlist below with live prices (green/red flash on each change),
  last update time and **Remove**. Up to 100 stocks.
- The pill in the top bar shows the live connection: **Live**, **Reconnecting…** (automatic, with backoff) or **Offline**.
- Change the watchlist in another tab or device and this tab shows a **Refresh** banner.
- Error messages include a trace ID: `grep -r <traceId> logs/` finds the request in every service's log.

## Services and ports

| Service | Port | Notes |
|---|---|---|
| api-gateway | **8080** | The only app port published in the `all` profile: UI, REST and WebSocket |
| web-client | 8081 | Static UI, reached through api-gateway |
| user-service | 8082 | Register, login, watchlist |
| market-data-service | 8083 | Symbols, latest prices, tick history |
| stream-gateway | 8084, 8085 | Client WebSockets (2 instances, load-balanced by api-gateway) |
| ingest-service | 8086 | Exchange feed → Kafka |
| exchange-simulator | 8087 | WS feed at `/feed` |
| Kafka UI | **8090** | http://localhost:8090 |
| Kafka | 9092 | From the host; containers use `kafka:29092` |
| Postgres | 5432 | db/user/password: `mockstocks` |
| Redis | 6379 | |

In the `all` profile the service ports (8081–8087) are reachable only inside the compose network.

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
   The second stream-gateway is optional locally; the api-gateway balances across whichever instances are healthy.

Running a built jar directly? Add the JDK 25 flags that `spring-boot:run` and the Docker images already pass:

```bash
java --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow -jar server/ingest-service/target/ingest-service.jar
```

Every setting has a localhost default, overridable with environment variables
(`KAFKA_BOOTSTRAP`, `POSTGRES_HOST`, `REDIS_HOST`, `JWT_SECRET`, `SERVER_PORT`, `INSTANCE_ID`, …).

## APIs by hand

Through the gateway on :8080 (in development mode the services' own ports work too):

```bash
curl -s -X POST localhost:8080/api/auth/register -H 'Content-Type: application/json' -d '{"name":"Ashish","email":"ash@example.com","password":"secret123"}'
```
```bash
TOKEN=$(curl -s -X POST localhost:8080/api/auth/login -H 'Content-Type: application/json' -d '{"email":"ash@example.com","password":"secret123"}' | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')
```
```bash
curl -s -X POST localhost:8080/api/watchlist -H "Authorization: Bearer $TOKEN" -H 'X-Session-Id: tab-1' -H 'Content-Type: application/json' -d '{"symbol":"AAPL"}'
```
```bash
curl -s 'localhost:8080/api/prices?symbols=AAPL,NVDA,JIO' -H "Authorization: Bearer $TOKEN"
```

Each price carries `src`: `CACHE` (Redis) or `DB` (Postgres fallback, e.g. while Redis is down). Each watchlist add
or remove publishes a `watchlist-events` record (visible in Kafka UI).

WebSocket: connect to `ws://localhost:8080/ws/stream?token=$TOKEN&sid=tab-1` (e.g. with `websocat`) and send:

```json
{"type":"subscribe","reqId":"r1","symbols":["AAPL","NVDA","JIO"]}
```

You get `subscribed`, a `snapshot` with the latest prices, then `ticks` frames every 50 ms.

## Logs and tracing

Each service writes to the console and to `logs/<service>/<service>.log` (scaled services get one file per instance,
e.g. `logs/stream-gateway/stream-gateway-1.log`). In containers `./logs` is mounted, so the files are on your machine.
Every line carries `[service,traceId,spanId]`:

```
2026-12-20T10:01:02.123Z  INFO [user-service,4bf92f3577b34da6a3ce929d0e0e4736,00f067aa0ba902b7] [user=…,sid=…] c.m.u.w.WatchlistService - Watchlist add symbol=AAPL size=3
```

REST responses return the trace ID in the `X-Trace-Id` header, and error bodies include it as well.
To follow one request across every service:

```bash
grep -r 4bf92f3577b34da6a3ce929d0e0e4736 logs/
```

The tick pipeline logs a stats line every 10 s per service. Set `MOCKSTOCKS_LOG_LEVEL=DEBUG` to log every tick at
every hop (a very large volume); by default 1 tick in 1,000 (`TICK_SAMPLE_EVERY`) is logged along its whole path.

## Load test

A small smoke test against the running stack (build the jar first with `cd server && mvn -pl load-tester -am package -DskipTests`):

```bash
java -jar server/load-tester/target/load-tester.jar --load-test.clients=100 --load-test.symbols-per-client=100 --load-test.duration-seconds=30
```

It registers a test account, opens the clients through :8080 (ramped over 10 s), subscribes each to random stocks and
prints latency percentiles every 5 s plus a `SUMMARY` line. On a laptop with the whole stack in a 4 GB VM:
100 clients × 100 stocks → ~8,500 ticks/s delivered, p50 30 ms, p99 ~55 ms steady state.
The architecture is sized for 10k clients (DESIGN.md §10); measuring that needs the gateways and the load generator
on separate machines.

## Troubleshooting

- **Port already in use:** another local Postgres, Redis or Kafka is running. Stop it, or change the host port in `docker-compose.yml`.
- **`podman compose` says "looking up compose provider failed":** install a provider (`brew install docker-compose`).
- **Containers restart or get killed, or Kafka UI spins on "Topics":** the VM is short of memory and the kernel
  killed Kafka (`podman inspect mockstocks-kafka-1 --format '{{.State.OOMKilled}}'` says `true`). Give the VM 6 GB
  (see Prerequisites).
- **Services can't reach Kafka from the host:** use `localhost:9092`. `kafka:29092` only works inside the compose network.
- **The UI looks out of date after a rebuild** (e.g. no "All stocks" list on the Search tab): your browser may still
  hold a copy cached before the cache headers were fixed. Hard-refresh once (Cmd+Shift+R / Ctrl+Shift+R).
  "All stocks" shows on the **Search** tab while the search box is empty.
- **"no configuration file provided":** run compose from the repository root, or pass `-f path/to/docker-compose.yml`.
- **Reset everything:** `docker compose --profile all down -v && rm -rf logs`
