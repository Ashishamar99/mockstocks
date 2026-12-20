package com.mockstocks.common.model;

/** Where a price shown to a client came from. */
public enum PriceSource {
    /** stream-gateway in-memory copy or Redis */
    CACHE,
    /** Postgres fallback */
    DB,
    /** live tick from Kafka */
    LIVE
}
