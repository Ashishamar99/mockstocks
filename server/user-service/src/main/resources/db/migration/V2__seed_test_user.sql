-- Default test account for local development and demos (documented in README.md):
--   email:    test.user@example.com
--   password: mockstocks-test-1
-- with a starter watchlist. Remove this migration (or change the password) before any shared or public deployment.
-- Safe on databases where the account already exists: both inserts skip existing rows.

INSERT INTO users (id, name, email, password_hash, created_at)
VALUES ('00000000-0000-4000-8000-000000000001', 'Test User', 'test.user@example.com',
        '$2a$10$G2zuwxad4zDWdiJrJrwaF.JVRi6QQmwSCOkMxVhLxu1aMF1AqUBwm', now())
ON CONFLICT (lower(email)) DO NOTHING;

INSERT INTO watchlist (user_id, symbol, added_at)
SELECT u.id, s.symbol, now()
FROM users u
CROSS JOIN (VALUES ('AAPL'), ('NVDA'), ('GOOGL'), ('MSFT'), ('AMZN'), ('JIO'), ('RELIANCE'), ('TCS')) AS s(symbol)
WHERE lower(u.email) = 'test.user@example.com'
ON CONFLICT (user_id, symbol) DO NOTHING;
