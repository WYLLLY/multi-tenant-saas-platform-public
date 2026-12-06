package com.acme.saas.platform.migration;

import java.util.Objects;
import org.flywaydb.core.Flyway;

/** Runs as a separate process; the web process never receives migration credentials. */
public final class MigrationMain {
  private MigrationMain() {}

  public static int migrate(String url, String password) {
    Objects.requireNonNull(url, "DATABASE_URL is required");
    Objects.requireNonNull(password, "APP_MIGRATOR_PASSWORD is required");
    return Flyway.configure()
        .dataSource(url, "app_migrator", password)
        .defaultSchema("migration")
        .createSchemas(false)
        .cleanDisabled(true)
        .load()
        .migrate()
        .migrationsExecuted;
  }

  public static void main(String[] args) {
    migrate(System.getenv("DATABASE_URL"), System.getenv("APP_MIGRATOR_PASSWORD"));
  }
}
