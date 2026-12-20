package com.mockstocks.loadtester;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.reactive.socket.WebSocketMessage;
import org.springframework.web.reactive.socket.client.ReactorNettyWebSocketClient;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Opens {@code clients} WebSockets through the api-gateway, subscribes each to random symbols and measures
 * exchange-timestamp → receive latency for every live tick (same host clock). Prints a line every 5 s and a summary.
 */
@Component
public class LoadTestRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(LoadTestRunner.class);
    private static final Pattern TICK_TS = Pattern.compile("\"ts\":(\\d+)");

    private final LoadTestProperties props;
    private final JsonMapper json;

    private final LatencyHistogram interval = new LatencyHistogram();
    private final long[] total = new long[10_000];
    private final AtomicInteger open = new AtomicInteger();
    private final AtomicInteger connectFailures = new AtomicInteger();
    private final AtomicInteger serverCloses = new AtomicInteger();
    private final LongAdder frames = new LongAdder();
    private final LongAdder snapshots = new LongAdder();
    private final LongAdder errors = new LongAdder();

    public LoadTestRunner(LoadTestProperties props, JsonMapper json) {
        this.props = props;
        this.json = json;
    }

    @Override
    public void run(String... args) throws Exception {
        WebClient http = WebClient.create(props.baseUrl());
        String token = login(http);
        List<String> symbols = symbols(http, token);
        int perClient = Math.min(Math.min(props.symbolsPerClient(), 100), symbols.size());
        log.info("Load test: clients={} symbolsPerClient={} ramp={}s duration={}s target={} symbolsAvailable={}",
                props.clients(), perClient, props.rampSeconds(), props.durationSeconds(), props.baseUrl(), symbols.size());

        ConnectionProvider pool = ConnectionProvider.builder("ws").maxConnections(props.clients() + 10).build();
        ReactorNettyWebSocketClient ws = new ReactorNettyWebSocketClient(HttpClient.create(pool));
        String wsBase = props.baseUrl().replaceFirst("^http", "ws") + "/ws/stream?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8) + "&sid=";

        Random random = new Random(42);
        List<Disposable> connections = new ArrayList<>(props.clients());
        long rampNanos = Duration.ofSeconds(Math.max(props.rampSeconds(), 0)).toNanos();
        long start = System.nanoTime();
        Disposable reporter = reporter(start);

        for (int i = 0; i < props.clients(); i++) {
            List<String> shuffled = new ArrayList<>(symbols);
            Collections.shuffle(shuffled, random);
            String subscribe = json.writeValueAsString(Map.of("type", "subscribe", "reqId", "r1",
                    "symbols", shuffled.subList(0, perClient)));
            connections.add(connect(ws, URI.create(wsBase + "load-" + i), subscribe));
            // ramp: pace connection opening evenly
            long due = start + rampNanos * (i + 1) / props.clients();
            long wait = due - System.nanoTime();
            if (wait > 0) {
                Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
            }
        }
        log.info("Ramp done: {} connections opened, {} failed", open.get(), connectFailures.get());
        Thread.sleep(Duration.ofSeconds(props.durationSeconds()));

        reporter.dispose();
        report("interval", System.nanoTime());
        connections.forEach(Disposable::dispose);
        summary();
        pool.dispose();
        System.exit(0);
    }

    private Disposable connect(ReactorNettyWebSocketClient ws, URI uri, String subscribe) {
        return ws.execute(uri, session -> {
                    open.incrementAndGet();
                    Mono<Void> send = session.send(Mono.just(session.textMessage(subscribe)));
                    Mono<Void> receive = session.receive()
                            .map(WebSocketMessage::getPayloadAsText)
                            .doOnNext(this::onFrame)
                            .then();
                    return send.then(receive);
                })
                .doFinally(signal -> open.decrementAndGet())
                .subscribe(
                        ok -> { },
                        e -> connectFailures.incrementAndGet(),
                        serverCloses::incrementAndGet);
    }

    private void onFrame(String frame) {
        long now = System.currentTimeMillis();
        if (frame.startsWith("{\"type\":\"ticks\"")) {
            frames.increment();
            Matcher m = TICK_TS.matcher(frame);
            while (m.find()) {
                interval.record(now - Long.parseLong(m.group(1)));
            }
        } else if (frame.startsWith("{\"type\":\"snapshot\"")) {
            snapshots.increment();
        } else if (frame.startsWith("{\"type\":\"error\"")) {
            errors.increment();
            log.warn("Server error: {}", frame);
        }
    }

    private Disposable reporter(long start) {
        return reactor.core.publisher.Flux.interval(Duration.ofSeconds(5)).subscribe(i -> report("t+" + (i + 1) * 5 + "s", start));
    }

    private synchronized void report(String label, long ignored) {
        long[] h = interval.drain();
        LatencyHistogram.merge(total, h);
        long n = LatencyHistogram.count(h);
        log.info("{}: open={} ticks={} ({}/s) p50={}ms p95={}ms p99={}ms max={}ms connectFailures={} serverCloses={}",
                label, open.get(), n, n / 5, LatencyHistogram.percentile(h, 0.50), LatencyHistogram.percentile(h, 0.95),
                LatencyHistogram.percentile(h, 0.99), LatencyHistogram.percentile(h, 1.0), connectFailures.get(),
                serverCloses.get());
    }

    private void summary() {
        long n = LatencyHistogram.count(total);
        log.info("SUMMARY clients={} ticksReceived={} frames={} ticksPerFrame={} snapshots={} serverErrors={} "
                        + "latency p50={}ms p95={}ms p99={}ms p99.9={}ms max={}ms connectFailures={} serverCloses={}",
                props.clients(), n, frames.sum(), frames.sum() == 0 ? 0 : String.format("%.1f", (double) n / frames.sum()),
                snapshots.sum(), errors.sum(), LatencyHistogram.percentile(total, 0.50),
                LatencyHistogram.percentile(total, 0.95), LatencyHistogram.percentile(total, 0.99),
                LatencyHistogram.percentile(total, 0.999), LatencyHistogram.percentile(total, 1.0),
                connectFailures.get(), serverCloses.get());
    }

    // ---------------------------------------------------------------- setup

    private String login(WebClient http) {
        Map<String, String> creds = Map.of("email", props.email(), "password", props.password());
        try {
            http.post().uri("/api/auth/register")
                    .bodyValue(Map.of("name", "Load Test", "email", props.email(), "password", props.password()))
                    .retrieve().toBodilessEntity().block(Duration.ofSeconds(10));
            log.info("Registered test account {}", props.email());
        } catch (WebClientResponseException.Conflict e) {
            log.info("Using existing test account {}", props.email());
        }
        JsonNode res = http.post().uri("/api/auth/login").bodyValue(creds)
                .retrieve().bodyToMono(JsonNode.class).block(Duration.ofSeconds(10));
        return res.get("token").asString();
    }

    private List<String> symbols(WebClient http, String token) {
        JsonNode list = http.get().uri("/api/symbols").header("Authorization", "Bearer " + token)
                .retrieve().bodyToMono(JsonNode.class).block(Duration.ofSeconds(10));
        List<String> out = new ArrayList<>();
        list.forEach(n -> out.add(n.get("symbol").asString()));
        return out;
    }
}
