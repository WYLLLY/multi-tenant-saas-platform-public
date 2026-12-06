CREATE TABLE identity.auth_sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES identity.users(id),
    security_version bigint NOT NULL CHECK (security_version >= 0),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    last_seen_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL DEFAULT (clock_timestamp()+interval '12 hours'),
    revoked_at timestamptz,
    CHECK (expires_at > created_at)
);
CREATE INDEX auth_sessions_user ON identity.auth_sessions(user_id);
CREATE INDEX auth_sessions_expiry ON identity.auth_sessions(expires_at);
GRANT SELECT, DELETE ON identity.auth_sessions TO app_web;
GRANT INSERT(id,user_id,security_version) ON identity.auth_sessions TO app_web;
GRANT UPDATE(last_seen_at,revoked_at) ON identity.auth_sessions TO app_web;

-- PostgreSQL schema from Spring Session JDBC, managed exclusively by Flyway.
CREATE TABLE identity.spring_session (
    primary_id char(36) NOT NULL PRIMARY KEY,
    session_id char(36) NOT NULL,
    creation_time bigint NOT NULL,
    last_access_time bigint NOT NULL,
    max_inactive_interval integer NOT NULL,
    expiry_time bigint NOT NULL,
    principal_name varchar(100)
);
CREATE UNIQUE INDEX spring_session_id ON identity.spring_session(session_id);
CREATE INDEX spring_session_expiry ON identity.spring_session(expiry_time);
CREATE INDEX spring_session_principal ON identity.spring_session(principal_name);
CREATE TABLE identity.spring_session_attributes (
    session_primary_id char(36) NOT NULL REFERENCES identity.spring_session(primary_id) ON DELETE CASCADE,
    attribute_name varchar(200) NOT NULL,
    attribute_bytes bytea NOT NULL,
    PRIMARY KEY(session_primary_id,attribute_name)
);
GRANT SELECT, INSERT, DELETE ON identity.spring_session, identity.spring_session_attributes TO app_web;
GRANT UPDATE(session_id,last_access_time,max_inactive_interval,expiry_time,principal_name) ON identity.spring_session TO app_web;
GRANT UPDATE(attribute_bytes) ON identity.spring_session_attributes TO app_web;
