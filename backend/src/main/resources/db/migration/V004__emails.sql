CREATE TABLE delivery.email_outbox (
 id uuid PRIMARY KEY,
 reference_id uuid NOT NULL,
 generation uuid NOT NULL,
 state varchar(12) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','PROCESSING','SENT','FAILED','CANCELLED','EXPIRED')),
 key_id varchar(80), nonce bytea UNIQUE, payload bytea,
 attempts integer NOT NULL DEFAULT 0 CHECK(attempts BETWEEN 0 AND 6),
 next_attempt_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 lease_id uuid, lease_until timestamptz,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 expires_at timestamptz NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 CHECK(expires_at>created_at),
 CHECK((state IN ('PENDING','PROCESSING') AND key_id IS NOT NULL AND octet_length(nonce)=12 AND payload IS NOT NULL) OR (state IN ('SENT','FAILED','CANCELLED','EXPIRED') AND key_id IS NULL AND nonce IS NULL AND payload IS NULL)),
 CHECK(state<>'PROCESSING' OR (lease_id IS NOT NULL AND lease_until IS NOT NULL))
);
CREATE INDEX email_outbox_ready ON delivery.email_outbox(state,next_attempt_at,lease_until);
CREATE INDEX email_outbox_reference ON delivery.email_outbox(reference_id,generation);
GRANT USAGE ON SCHEMA delivery TO app_web,app_mailer;
GRANT INSERT(id,reference_id,generation,key_id,nonce,payload,expires_at) ON delivery.email_outbox TO app_web;
GRANT SELECT(id,reference_id,generation,state,attempts,created_at,expires_at,updated_at) ON delivery.email_outbox TO app_web;
GRANT UPDATE(state,key_id,nonce,payload,lease_id,lease_until,updated_at) ON delivery.email_outbox TO app_web;
GRANT SELECT,DELETE ON delivery.email_outbox TO app_mailer;
GRANT UPDATE(state,key_id,nonce,payload,attempts,next_attempt_at,lease_id,lease_until,updated_at) ON delivery.email_outbox TO app_mailer;
