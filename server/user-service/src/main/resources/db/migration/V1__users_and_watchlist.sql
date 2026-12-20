-- Owned by user-service. Schema: users
CREATE TABLE users (
    id            UUID         PRIMARY KEY,
    name          VARCHAR(100) NOT NULL,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_users_email ON users (lower(email));

CREATE TABLE watchlist (
    user_id  UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    symbol   VARCHAR(16) NOT NULL,
    added_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, symbol)
);
-- The 100-per-user limit is enforced by user-service inside the insert transaction.
