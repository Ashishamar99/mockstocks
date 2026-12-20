package com.mockstocks.common.tracing;

/** Header names and MDC keys shared by all services. */
public final class TraceKeys {

    /** Response header carrying the trace ID back to the browser. */
    public static final String HEADER_TRACE_ID = "X-Trace-Id";
    /** Set by api-gateway after JWT validation; any inbound copy from a client is stripped. */
    public static final String HEADER_USER_ID = "X-User-Id";
    /** Browser-tab session ID, sent on every REST call. */
    public static final String HEADER_SESSION_ID = "X-Session-Id";

    /** MDC keys (traceId/spanId are filled by Micrometer Tracing). */
    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_SPAN_ID = "spanId";
    public static final String MDC_USER_ID = "userId";
    public static final String MDC_SESSION_ID = "sid";
    public static final String MDC_SYMBOL = "symbol";

    private TraceKeys() {
    }
}
