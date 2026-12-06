package com.acme.saas;

import java.nio.file.Path;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

final class PostgresFixture {
  static final String WEB_PASSWORD = "disposable-web-test-only";
  static final String MIGRATOR_PASSWORD = "disposable-migrator-test-only";
  static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(
              org.testcontainers.utility.DockerImageName.parse(
                      "postgres:18-alpine@sha256:123b17998ccaf47e53b502e8c6a1e79afd8f579c6f3eec83c563da026f957395")
                  .asCompatibleSubstituteFor("postgres"))
          .withDatabaseName("saas_test")
          .withUsername("test_admin")
          .withPassword("disposable-admin-test-only")
          .withEnv("APP_WEB_PASSWORD", WEB_PASSWORD)
          .withEnv("APP_MIGRATOR_PASSWORD", MIGRATOR_PASSWORD)
          .withEnv("APP_MAILER_PASSWORD", "disposable-mailer-test-only")
          .withCopyFileToContainer(
              MountableFile.forHostPath(Path.of("../infra/postgres/01-roles.sh"), 0755),
              "/docker-entrypoint-initdb.d/01-roles.sh");

  static {
    POSTGRES.start();
  }

  static void configure(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    properties.add("spring.datasource.password", () -> WEB_PASSWORD);
    properties.add("spring.datasource.hikari.maximum-pool-size", () -> 1);
    properties.add("spring.flyway.enabled", () -> true);
    properties.add("spring.flyway.url", POSTGRES::getJdbcUrl);
    properties.add("spring.flyway.user", () -> "app_migrator");
    properties.add("spring.flyway.password", () -> MIGRATOR_PASSWORD);
    properties.add("spring.session.jdbc.table-name", () -> "identity.spring_session");
    properties.add("spring.session.jdbc.initialize-schema", () -> "never");
    properties.add("app.session.secure", () -> false);
    properties.add("app.session.cookie-name", () -> "SAAS_TEST_SESSION");
    properties.add("app.rate-limit-key", () -> "11".repeat(32));
    properties.add("app.mail.key", () -> "22".repeat(32));
    properties.add("app.mail.key-id", () -> "test-v1");
    properties.add("app.mail.worker-enabled", () -> false);
    properties.add("app.maintenance.enabled", () -> false);
  }

  private PostgresFixture() {}
}
