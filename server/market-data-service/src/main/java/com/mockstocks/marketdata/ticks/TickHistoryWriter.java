package com.mockstocks.marketdata.ticks;

import com.mockstocks.common.logging.ThrottledLogger;
import com.mockstocks.common.model.PriceSnapshot;
import com.mockstocks.common.model.PriceSource;
import com.mockstocks.common.model.Tick;
import com.mockstocks.marketdata.MarketDataProperties;
import com.mockstocks.marketdata.MarketDataStats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.RoundingMode;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Writes tick history to Postgres off the consumer thread: the whiteboard's "Batch 1, Batch 2".
 * Ticks are queued, then inserted in batches of {@code db-batch-size} or every {@code db-flush-interval-ms}.
 * A failed batch is retried with backoff (1 s to 30 s) and never blocks the Redis update. If Postgres stays down
 * long enough to fill the queue, the oldest ticks are dropped and counted.
 * Inserts use {@code ON CONFLICT DO NOTHING} because Kafka may redeliver records.
 */
@Component
public class TickHistoryWriter implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TickHistoryWriter.class);
    private static final String INSERT = """
            INSERT INTO ticks (symbol, seq, price, exchange_ts) VALUES (?, ?, ?, ?)
            ON CONFLICT (symbol, seq) DO NOTHING""";
    private static final String LATEST = """
            SELECT DISTINCT ON (symbol) symbol, price, exchange_ts, seq
            FROM ticks WHERE symbol = ANY (?) ORDER BY symbol, seq DESC""";

    private final JdbcTemplate jdbc;
    private final MarketDataProperties props;
    private final MarketDataStats stats;
    private final BlockingQueue<Tick> queue;
    private final ThrottledLogger throttled = new ThrottledLogger(log, 10_000);
    private Thread worker;
    private volatile boolean running;

    public TickHistoryWriter(JdbcTemplate jdbc, MarketDataProperties props, MarketDataStats stats) {
        this.jdbc = jdbc;
        this.props = props;
        this.stats = stats;
        this.queue = new ArrayBlockingQueue<>(props.dbQueueCapacity());
        stats.bindDbQueue(queue::size);
    }

    /** Called from the Kafka consumer thread; never blocks. */
    public void enqueue(List<Tick> ticks) {
        for (Tick t : ticks) {
            while (!queue.offer(t)) {
                if (queue.poll() != null) {
                    stats.dbDropped.increment();
                    throttled.error("dropped", "Tick history queue full (capacity={}); dropping oldest ticks", props.dbQueueCapacity());
                }
            }
        }
    }

    /** Latest stored tick per symbol, used when Redis has no price. */
    public Map<String, PriceSnapshot> latest(List<String> symbols) {
        Map<String, PriceSnapshot> out = new HashMap<>();
        jdbc.query(con -> {
            var ps = con.prepareStatement(LATEST);
            ps.setArray(1, con.createArrayOf("varchar", symbols.toArray()));
            return ps;
        }, rs -> {
            String s = rs.getString("symbol");
            // stored as NUMERIC(14,4); return 2 decimals like the live feed and Redis
            out.put(s, new PriceSnapshot(s, rs.getBigDecimal("price").setScale(2, RoundingMode.HALF_UP), rs.getTimestamp("exchange_ts").getTime(),
                    rs.getLong("seq"), PriceSource.DB));
        });
        return out;
    }

    @Override
    public void start() {
        running = true;
        worker = Thread.ofPlatform().name("tick-history-writer").daemon().start(this::runLoop);
        log.info("Tick history writer started: batchSize={} flushIntervalMs={} queueCapacity={}",
                props.dbBatchSize(), props.dbFlushIntervalMs(), props.dbQueueCapacity());
    }

    @Override
    public void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        log.info("Tick history writer stopped; {} ticks left unwritten", queue.size());
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void runLoop() {
        List<Tick> batch = new ArrayList<>(props.dbBatchSize());
        long backoffMs = 1_000;
        while (running) {
            try {
                if (batch.isEmpty()) {
                    fill(batch);
                }
                if (batch.isEmpty()) {
                    continue;
                }
                write(batch);
                batch.clear();
                backoffMs = 1_000;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                stats.dbErrors.increment();
                throttled.error("write", "Tick history batch of {} failed, retrying in {} ms: {}",
                        batch.size(), backoffMs, e.toString());
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                backoffMs = Math.min(backoffMs * 2, 30_000);
            }
        }
    }

    /** Collects up to one batch, waiting at most the flush interval from the first tick. */
    private void fill(List<Tick> batch) throws InterruptedException {
        Tick first = queue.poll(props.dbFlushIntervalMs(), TimeUnit.MILLISECONDS);
        if (first == null) {
            return;
        }
        batch.add(first);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(props.dbFlushIntervalMs());
        while (batch.size() < props.dbBatchSize()) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                break;
            }
            Tick t = queue.poll(left, TimeUnit.NANOSECONDS);
            if (t == null) {
                break;
            }
            batch.add(t);
            queue.drainTo(batch, props.dbBatchSize() - batch.size());
        }
    }

    private void write(List<Tick> batch) {
        jdbc.batchUpdate(INSERT, batch, batch.size(), (ps, t) -> {
            ps.setString(1, t.symbol());
            ps.setLong(2, t.seq());
            ps.setBigDecimal(3, t.price());
            ps.setTimestamp(4, new Timestamp(t.exchangeTs()));
        });
        stats.dbWritten.increment(batch.size());
        for (Tick t : batch) {
            if (t.sampled()) {
                try (var ignored = MDC.putCloseable("traceId", t.traceId())) {
                    log.info("Sampled tick persisted symbol={} seq={} batchSize={} ageMs={}",
                            t.symbol(), t.seq(), batch.size(), System.currentTimeMillis() - t.exchangeTs());
                }
            }
        }
    }

    /** Hourly cleanup of history older than the retention window (DESIGN.md §8). */
    @Scheduled(fixedRate = 3_600_000, initialDelay = 60_000)
    void deleteExpired() {
        try {
            int deleted = jdbc.update("DELETE FROM ticks WHERE exchange_ts < now() - make_interval(hours => ?)",
                    props.tickRetentionHours());
            log.info("Retention cleanup deleted {} ticks older than {} h", deleted, props.tickRetentionHours());
        } catch (RuntimeException e) {
            log.error("Retention cleanup failed", e);
        }
    }
}
