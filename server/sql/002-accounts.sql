-- Применить после schema.sql. Старые заказы остаются без владельца.
BEGIN;

CREATE TABLE IF NOT EXISTS auth_workspaces (
    id VARCHAR(40) PRIMARY KEY
);
INSERT INTO auth_workspaces (id) VALUES ('demo') ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS auth_accounts (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    full_name VARCHAR(100) NOT NULL,
    password_hash TEXT NOT NULL,
    role VARCHAR(12) NOT NULL DEFAULT 'CUSTOMER' CHECK (role IN ('CUSTOMER', 'EMPLOYEE', 'ADMIN')),
    workspace_id VARCHAR(40) NOT NULL DEFAULT 'demo' REFERENCES auth_workspaces (id),
    totp_secret TEXT,
    last_totp_step BIGINT NOT NULL DEFAULT -1,
    login_failures INT NOT NULL DEFAULT 0,
    login_locked_until TIMESTAMPTZ,
    factor_failures INT NOT NULL DEFAULT 0,
    factor_locked_until TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS auth_sessions (
    token_hash CHAR(64) PRIMARY KEY,
    account_id BIGINT NOT NULL REFERENCES auth_accounts (id) ON DELETE CASCADE,
    state VARCHAR(24) NOT NULL CHECK (state IN ('AUTHENTICATED', 'TOTP_REQUIRED', 'TOTP_SETUP_REQUIRED')),
    password_verified_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    setup_secret TEXT,
    setup_expires_at TIMESTAMPTZ
);
CREATE INDEX IF NOT EXISTS auth_sessions_account_idx ON auth_sessions (account_id);

CREATE TABLE IF NOT EXISTS auth_recovery_codes (
    account_id BIGINT NOT NULL REFERENCES auth_accounts (id) ON DELETE CASCADE,
    code_hash CHAR(64) NOT NULL,
    PRIMARY KEY (account_id, code_hash)
);

CREATE TABLE IF NOT EXISTS auth_role_events (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    actor_id BIGINT NOT NULL REFERENCES auth_accounts (id),
    account_id BIGINT NOT NULL REFERENCES auth_accounts (id),
    old_role VARCHAR(12) NOT NULL,
    new_role VARCHAR(12) NOT NULL,
    old_workspace_id VARCHAR(40) NOT NULL,
    new_workspace_id VARCHAR(40) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL
);

ALTER TABLE orders
    ADD COLUMN IF NOT EXISTS owner_account_id BIGINT REFERENCES auth_accounts (id),
    ADD COLUMN IF NOT EXISTS workspace_id VARCHAR(40) NOT NULL DEFAULT 'demo' REFERENCES auth_workspaces (id);
CREATE INDEX IF NOT EXISTS orders_owner_idx ON orders (owner_account_id, id);
CREATE INDEX IF NOT EXISTS orders_workspace_idx ON orders (workspace_id, id);

COMMIT;
