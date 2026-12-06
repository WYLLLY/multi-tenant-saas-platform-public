package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

class ProductionConfigurationTest {
  @Test
  void productionRefusesAnHttpPublicOrigin() {
    com.acme.saas.platform.migration.MigrationMain.migrate(
        PostgresFixture.POSTGRES.getJdbcUrl(), PostgresFixture.MIGRATOR_PASSWORD);
    assertThatThrownBy(
            () -> {
              try (var context =
                  new SpringApplicationBuilder(SaasApplication.class)
                      .run(
                          "--spring.profiles.active=production",
                          "--server.port=0",
                          "--spring.datasource.url=" + PostgresFixture.POSTGRES.getJdbcUrl(),
                          "--spring.datasource.password=" + PostgresFixture.WEB_PASSWORD,
                          "--spring.flyway.enabled=false",
                          "--app.rate-limit-key=" + "11".repeat(32),
                          "--app.mail.key=" + "22".repeat(32),
                          "--app.mail.key-id=test-v1",
                          "--app.mail.worker-enabled=false",
                          "--app.maintenance.enabled=false",
                          "--app.public-origin=http://localhost:4173",
                          "--app.session.secure=true",
                          "--app.session.cookie-name=__Host-SESSION")) {}
            })
        .hasRootCauseMessage("Production requires an HTTPS public origin");
  }
}
