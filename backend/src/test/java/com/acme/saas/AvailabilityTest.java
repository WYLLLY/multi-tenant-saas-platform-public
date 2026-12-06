package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AvailabilityTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry properties) {
    PostgresFixture.configure(properties);
  }

  @Value("${local.server.port}")
  int port;

  final HttpClient client = HttpClient.newHttpClient();

  int status(String probe) throws Exception {
    return client
        .send(
            HttpRequest.newBuilder(
                    URI.create("http://localhost:" + port + "/actuator/health/" + probe))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.discarding())
        .statusCode();
  }

  @Test
  void schemaFailureAffectsReadinessOnly() throws Exception {
    try (var connection =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(),
            "app_migrator",
            PostgresFixture.MIGRATOR_PASSWORD)) {
      try {
        connection.createStatement().execute("update app.infrastructure_status set ready=false");
        assertThat(status("readiness")).isEqualTo(503);
        assertThat(status("liveness")).isEqualTo(200);
      } finally {
        connection.createStatement().execute("update app.infrastructure_status set ready=true");
      }
    }
    assertThat(status("readiness")).isEqualTo(200);
  }

  @Test
  void realDatabaseOutageFailsReadinessButLivenessAndRecoveryWork() throws Exception {
    try (var admin =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(),
            PostgresFixture.POSTGRES.getUsername(),
            PostgresFixture.POSTGRES.getPassword())) {
      try {
        admin.createStatement().execute("alter role app_web nologin");
        admin
            .createStatement()
            .execute(
                "select pg_terminate_backend(pid) from pg_stat_activity where usename='app_web'");
        assertThat(status("readiness")).isEqualTo(503);
        assertThat(status("liveness")).isEqualTo(200);
      } finally {
        admin.createStatement().execute("alter role app_web login");
      }
    }
    org.awaitility.Awaitility.await()
        .atMost(java.time.Duration.ofSeconds(15))
        .untilAsserted(() -> assertThat(status("readiness")).isEqualTo(200));
  }

  @org.springframework.beans.factory.annotation.Autowired
  org.springframework.jdbc.core.JdbcTemplate jdbc;

  @org.springframework.beans.factory.annotation.Autowired
  org.springframework.security.crypto.password.PasswordEncoder encoder;

  @Test
  void sessionStoreOutageReturnsUnavailableAndNeverAuthorizes() throws Exception {
    jdbc.update("delete from identity.rate_limit_buckets");
    var id = java.util.UUID.randomUUID();
    String email = id + "@example.test";
    jdbc.update(
        "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
        id,
        email,
        "Outage",
        encoder.encode("Correct-Horse-2026"));
    var browser = new ApiBrowser(port);
    assertThat(browser.login(email, "Correct-Horse-2026")).isEqualTo(200);
    try (var admin = OrganizationSqlTest.admin()) {
      try {
        OrganizationSqlTest.sql(admin, "alter role app_web nologin");
        OrganizationSqlTest.sql(
            admin,
            "select pg_terminate_backend(pid) from pg_stat_activity where usename='app_web'");
        var response = browser.json("GET", "/api/v1/me", null);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
            .contains("application/problem+json");
      } finally {
        OrganizationSqlTest.sql(admin, "alter role app_web login");
      }
    }
  }
}
