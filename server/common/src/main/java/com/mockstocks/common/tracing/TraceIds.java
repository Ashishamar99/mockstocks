package com.mockstocks.common.tracing;

import java.util.UUID;

/** Trace IDs are 128-bit random values written as 32 lowercase hex chars (a UUID without hyphens, W3C format). */
public final class TraceIds {

    private TraceIds() {
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
