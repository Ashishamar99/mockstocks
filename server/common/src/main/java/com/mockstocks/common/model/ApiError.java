package com.mockstocks.common.model;

import java.time.Instant;

/** Error body returned by every REST service. Always carries the trace ID for log lookup. */
public record ApiError(Instant timestamp, int status, String error, String message, String path, String traceId) {
}
