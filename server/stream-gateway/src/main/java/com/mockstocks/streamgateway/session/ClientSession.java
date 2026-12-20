package com.mockstocks.streamgateway.session;

import com.mockstocks.common.model.PriceSource;
import com.mockstocks.common.model.Tick;
import com.mockstocks.common.ws.ServerMessages;
import com.mockstocks.common.ws.WsTick;
import io.micrometer.tracing.Span;
import org.springframework.web.reactive.socket.CloseStatus;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * One browser WebSocket connection.
 *
 * <p>Live ticks are not sent one by one. The Kafka thread {@link #offer}s them into {@code pending}, which keeps only
 * the newest tick per symbol (merging), and the flusher calls {@link #flush} every 50 ms to send everything pending as
 * one {@code ticks} frame. If the previous frames are still waiting to be written, the flush is skipped and merging
 * continues; a client that stays behind is reported as slow (DESIGN.md §7).
 *
 * <p>{@code lastSentSeq} guarantees a client never receives an older price after a newer one, whether it came from a
 * snapshot or a live tick (DESIGN.md §6.2).
 */
public final class ClientSession {

    /** Frames queued for writing before {@link #emit} reports overflow. */
    static final int OUTBOUND_CAPACITY = 64;
    /** More than this many queued frames means the client is behind. */
    static final int BACKLOG_LIMIT = 1;

    public enum FlushResult { IDLE, SENT, SKIPPED, SLOW }

    private final String id;
    private final String userId;
    private final String sid;
    private final Span connectionSpan;
    private final Instant connectedAt = Instant.now();
    private final JsonMapper json;
    private final Consumer<CloseStatus> closer;

    private final Set<String> symbols = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, WsTick> pending = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> lastSentSeq = new ConcurrentHashMap<>();
    private final Queue<String> outboundQueue = new ArrayBlockingQueue<>(OUTBOUND_CAPACITY);
    private final Sinks.Many<String> outbound = Sinks.many().unicast().onBackpressureBuffer(outboundQueue);
    private int behind;
    private volatile boolean closed;

    public ClientSession(String id, String userId, String sid, Span connectionSpan, JsonMapper json,
                         Consumer<CloseStatus> closer) {
        this.id = id;
        this.userId = userId;
        this.sid = sid;
        this.connectionSpan = connectionSpan;
        this.json = json;
        this.closer = closer;
    }

    /** Text frames to write to the socket. */
    public Flux<String> outbound() {
        return outbound.asFlux();
    }

    // ---------------------------------------------------------------- live ticks

    /** Kafka thread: queue a live tick, replacing an older pending one. @return true if it replaced one (merged) */
    public boolean offer(Tick tick) {
        if (!symbols.contains(tick.symbol())) {
            return false;
        }
        WsTick incoming = new WsTick(tick.symbol(), tick.price(), tick.exchangeTs(), tick.seq(), PriceSource.LIVE);
        boolean[] merged = {false};
        pending.merge(tick.symbol(), incoming, (old, neu) -> {
            merged[0] = true;
            return neu.q() > old.q() ? neu : old;
        });
        return merged[0];
    }

    /** Flusher thread: send everything pending as one frame, unless the client is behind. */
    public FlushResult flush(int slowConsumerFlushes, Consumer<List<WsTick>> onSent) {
        if (closed) {
            return FlushResult.IDLE;
        }
        if (pending.isEmpty()) {
            behind = 0;
            return FlushResult.IDLE;
        }
        if (outboundQueue.size() > BACKLOG_LIMIT) {
            return ++behind >= slowConsumerFlushes ? FlushResult.SLOW : FlushResult.SKIPPED;
        }
        behind = 0;
        List<WsTick> batch = new ArrayList<>(pending.size());
        for (String symbol : pending.keySet()) {
            WsTick t = pending.remove(symbol);
            if (t != null && symbols.contains(symbol) && advance(symbol, t.q())) {
                batch.add(t);
            }
        }
        if (batch.isEmpty()) {
            return FlushResult.IDLE;
        }
        if (!emit(ServerMessages.Ticks.of(batch))) {
            return FlushResult.SLOW;
        }
        onSent.accept(batch);
        return FlushResult.SENT;
    }

    // ---------------------------------------------------------------- snapshots and control messages

    /** Sends the snapshot ticks that are newer than what the client already has. @return how many were sent */
    public int sendSnapshot(List<WsTick> snapshot) {
        List<WsTick> fresh = snapshot.stream()
                .filter(t -> symbols.contains(t.s()) && advance(t.s(), t.q()))
                .toList();
        if (!fresh.isEmpty()) {
            emit(ServerMessages.Snapshot.of(fresh));
        }
        return fresh.size();
    }

    /** Serialize and queue a message. Synchronized: several threads write to one session. @return false on overflow */
    public synchronized boolean emit(Object message) {
        if (closed) {
            return false;
        }
        Sinks.EmitResult result = outbound.tryEmitNext(json.writeValueAsString(message));
        return result.isSuccess();
    }

    // ---------------------------------------------------------------- subscriptions

    /** @return the symbols that were newly added */
    List<String> addSymbols(List<String> requested) {
        return requested.stream().filter(symbols::add).toList();
    }

    /** @return the symbols that were actually removed */
    List<String> removeSymbols(List<String> requested) {
        List<String> removed = requested.stream().filter(symbols::remove).toList();
        removed.forEach(s -> {
            pending.remove(s);
            lastSentSeq.remove(s);
        });
        return removed;
    }

    public Set<String> symbols() {
        return symbols;
    }

    // ---------------------------------------------------------------- lifecycle

    public void close(CloseStatus status) {
        if (!closed) {
            closed = true;
            outbound.tryEmitComplete();
            closer.accept(status);
        }
    }

    void markClosed() {
        closed = true;
        outbound.tryEmitComplete();
    }

    public boolean isClosed() {
        return closed;
    }

    /** Atomically raises lastSentSeq. @return true if seq is newer than anything sent for the symbol */
    private boolean advance(String symbol, long seq) {
        boolean[] newer = {false};
        lastSentSeq.compute(symbol, (k, prev) -> {
            if (prev == null || seq > prev) {
                newer[0] = true;
                return seq;
            }
            return prev;
        });
        return newer[0];
    }

    public String id() {
        return id;
    }

    public String userId() {
        return userId;
    }

    public String sid() {
        return sid;
    }

    public Span connectionSpan() {
        return connectionSpan;
    }

    public Instant connectedAt() {
        return connectedAt;
    }
}
