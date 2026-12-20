package com.mockstocks.common.ws;

import java.util.List;

/** Browser to stream-gateway: {@code subscribe}, {@code unsubscribe} or {@code ping}. */
public record ClientMessage(String type, String reqId, List<String> symbols) {
    public static final String SUBSCRIBE = "subscribe";
    public static final String UNSUBSCRIBE = "unsubscribe";
    public static final String PING = "ping";
}
