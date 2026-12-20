package com.mockstocks.common.ws;

import com.mockstocks.common.model.WatchlistAction;

import java.util.List;

/** stream-gateway to browser messages. Each carries its {@code type} so the browser can switch on it. */
public final class ServerMessages {

    public record Subscribed(String type, String reqId, List<String> symbols, String traceId) {
        public static Subscribed of(String reqId, List<String> symbols, String traceId) {
            return new Subscribed("subscribed", reqId, symbols, traceId);
        }
    }

    public record Unsubscribed(String type, String reqId, List<String> symbols, String traceId) {
        public static Unsubscribed of(String reqId, List<String> symbols, String traceId) {
            return new Unsubscribed("unsubscribed", reqId, symbols, traceId);
        }
    }

    public record Snapshot(String type, List<WsTick> data) {
        public static Snapshot of(List<WsTick> data) {
            return new Snapshot("snapshot", data);
        }
    }

    public record Ticks(String type, List<WsTick> data) {
        public static Ticks of(List<WsTick> data) {
            return new Ticks("ticks", data);
        }
    }

    public record WatchlistChanged(String type, WatchlistAction action, String symbol) {
        public static WatchlistChanged of(WatchlistAction action, String symbol) {
            return new WatchlistChanged("watchlist_changed", action, symbol);
        }
    }

    public record Error(String type, String reqId, String code, String message, String traceId) {
        public static Error of(String reqId, String code, String message, String traceId) {
            return new Error("error", reqId, code, message, traceId);
        }
    }

    public record Pong(String type) {
        public static final Pong INSTANCE = new Pong("pong");
    }

    /** Error codes. */
    public static final String SUB_LIMIT = "SUB_LIMIT";
    public static final String UNKNOWN_SYMBOL = "UNKNOWN_SYMBOL";
    public static final String BAD_REQUEST = "BAD_REQUEST";
    public static final String UNAUTHORIZED = "UNAUTHORIZED";

    /** Max symbols per connection (and per watchlist). */
    public static final int MAX_SUBSCRIPTIONS = 100;

    private ServerMessages() {
    }
}
