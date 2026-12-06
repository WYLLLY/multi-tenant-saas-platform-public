CREATE SCHEMA app AUTHORIZATION app_migrator;
CREATE SCHEMA identity AUTHORIZATION app_migrator;
CREATE SCHEMA delivery AUTHORIZATION app_migrator;
REVOKE ALL ON SCHEMA app, identity, delivery, migration FROM PUBLIC;
GRANT USAGE ON SCHEMA app, identity, migration TO app_web;
GRANT USAGE ON SCHEMA delivery TO app_web, app_mailer;

CREATE TABLE app.infrastructure_status (
    id integer PRIMARY KEY CHECK (id = 1),
    ready boolean NOT NULL
);
INSERT INTO app.infrastructure_status (id, ready) VALUES (1, true);
GRANT SELECT ON app.infrastructure_status TO app_web;
GRANT SELECT ON migration.flyway_schema_history TO app_web;

ALTER DEFAULT PRIVILEGES FOR ROLE app_migrator IN SCHEMA app, identity, delivery
    REVOKE ALL ON TABLES FROM PUBLIC;
-- Future migrations grant only the operations/columns their new tables require.
