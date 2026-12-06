CREATE TABLE identity.users (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE CHECK (email = lower(btrim(email))),
    display_name varchar(120) NOT NULL CHECK (length(btrim(display_name)) > 0),
    password_hash varchar(512) NOT NULL,
    email_verified boolean NOT NULL DEFAULT false,
    must_reset_password boolean NOT NULL DEFAULT false,
    security_version bigint NOT NULL DEFAULT 0 CHECK (security_version >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE identity.tokens (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES identity.users(id),
    purpose varchar(16) NOT NULL CHECK (purpose IN ('VERIFICATION','RESET')),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    generation uuid NOT NULL,
    state varchar(12) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','CONSUMED','REVOKED','EXPIRED')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL,
    consumed_at timestamptz,
    CHECK (expires_at > created_at),
    CHECK (state <> 'CONSUMED' OR consumed_at IS NOT NULL)
);
CREATE UNIQUE INDEX identity_token_current ON identity.tokens(user_id,purpose) WHERE state='PENDING';
CREATE INDEX identity_tokens_expiry ON identity.tokens(expires_at);
CREATE TABLE identity.rate_limit_buckets (
    bucket_key varchar(128) NOT NULL,
    window_start timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts > 0),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY(bucket_key,window_start)
);
CREATE INDEX identity_rate_limit_expiry ON identity.rate_limit_buckets(expires_at);
CREATE TABLE identity.security_events (
    id uuid PRIMARY KEY,
    actor_user_id uuid REFERENCES identity.users(id),
    action varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    details jsonb NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(details)='object')
);
GRANT SELECT, INSERT ON identity.users, identity.tokens TO app_web;
GRANT UPDATE(display_name,password_hash,email_verified,must_reset_password,security_version,updated_at) ON identity.users TO app_web;
GRANT UPDATE(state,consumed_at) ON identity.tokens TO app_web;
GRANT DELETE ON identity.tokens TO app_web;
GRANT SELECT, INSERT, DELETE ON identity.rate_limit_buckets TO app_web;
GRANT UPDATE(attempts) ON identity.rate_limit_buckets TO app_web;
GRANT INSERT ON identity.security_events TO app_web;
