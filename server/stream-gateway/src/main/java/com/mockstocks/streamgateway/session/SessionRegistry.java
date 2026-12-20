package com.mockstocks.streamgateway.session;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.CloseStatus;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * All sessions on this instance, indexed by symbol (looked up for every tick) and by user (for watchlist events).
 * Index updates use {@code compute} so a symbol's subscriber set is never removed while a subscribe is adding to it.
 */
@Component
public class SessionRegistry implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(SessionRegistry.class);

    private final ConcurrentHashMap<String, ClientSession> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<ClientSession>> bySymbol = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<ClientSession>> byUser = new ConcurrentHashMap<>();
    private volatile boolean running;
    private volatile boolean accepting = true;

    /** False once shutdown has begun: new connections are turned away so they reconnect to another instance. */
    public boolean isAccepting() {
        return accepting;
    }

    public void register(ClientSession s) {
        sessions.put(s.id(), s);
        byUser.compute(s.userId(), (k, set) -> add(set, s));
    }

    public void unregister(ClientSession s) {
        s.markClosed();
        sessions.remove(s.id());
        unsubscribe(s, List.copyOf(s.symbols()));
        byUser.computeIfPresent(s.userId(), (k, set) -> remove(set, s));
    }

    /** @return the symbols that were newly subscribed */
    public List<String> subscribe(ClientSession s, List<String> symbols) {
        List<String> added = s.addSymbols(symbols);
        added.forEach(sym -> bySymbol.compute(sym, (k, set) -> add(set, s)));
        return added;
    }

    /** @return the symbols that were actually unsubscribed */
    public List<String> unsubscribe(ClientSession s, List<String> symbols) {
        List<String> removed = s.removeSymbols(symbols);
        removed.forEach(sym -> bySymbol.computeIfPresent(sym, (k, set) -> remove(set, s)));
        return removed;
    }

    /** Subscribers of a symbol, or an empty set: such ticks are dropped. */
    public Set<ClientSession> subscribers(String symbol) {
        return bySymbol.getOrDefault(symbol, Set.of());
    }

    public Set<ClientSession> sessionsOf(String userId) {
        return byUser.getOrDefault(userId, Set.of());
    }

    public Collection<ClientSession> all() {
        return sessions.values();
    }

    public int sessionCount() {
        return sessions.size();
    }

    public int subscriptionCount() {
        return bySymbol.values().stream().mapToInt(Set::size).sum();
    }

    private static Set<ClientSession> add(Set<ClientSession> set, ClientSession s) {
        Set<ClientSession> out = set == null ? ConcurrentHashMap.newKeySet() : set;
        out.add(s);
        return out;
    }

    private static Set<ClientSession> remove(Set<ClientSession> set, ClientSession s) {
        set.remove(s);
        return set.isEmpty() ? null : set;
    }

    @Override
    public void start() {
        running = true;
        accepting = true;
    }

    /** Graceful shutdown: tell every client to reconnect (1001), so they move to another instance. */
    @Override
    public void stop() {
        running = false;
        accepting = false;
        int n = sessions.size();
        sessions.values().forEach(s -> s.close(CloseStatus.GOING_AWAY));
        log.info("Closed {} sessions with 1001 (going away)", n);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Stop after the web server stops accepting new connections, before Kafka listeners stop. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 1;
    }
}
