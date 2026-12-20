-- Owned by market-data-service. Schema: market
CREATE TABLE symbols (
    symbol     VARCHAR(16)   PRIMARY KEY,
    name       VARCHAR(128)  NOT NULL,
    base_price NUMERIC(14,4) NOT NULL
);

-- Tick history, written in batches with ON CONFLICT (symbol, seq) DO NOTHING (Kafka is at-least-once).
CREATE TABLE ticks (
    symbol      VARCHAR(16)   NOT NULL,
    seq         BIGINT        NOT NULL,
    price       NUMERIC(14,4) NOT NULL,
    exchange_ts TIMESTAMPTZ   NOT NULL,
    PRIMARY KEY (symbol, seq)
);
CREATE INDEX ix_ticks_exchange_ts ON ticks (exchange_ts);
