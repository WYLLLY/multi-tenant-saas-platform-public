package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.acme.saas.platform.tenant.TenantTransactionExecutor;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FoundationTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry properties) {
    PostgresFixture.configure(properties);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired TenantTransactionExecutor tenant;
  final HttpClient client = HttpClient.newHttpClient();

  HttpResponse<String> get(String path) throws Exception {
    return client.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void livenessIsPublicAndContainsNoDetails() throws Exception {
    var response = get("/actuator/health/liveness");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEqualTo("{\"status\":\"UP\"}");
  }

  @Test
  void readinessIncludesSchemaAndLeastPrivilegeChecks() throws Exception {
    var response = get("/actuator/health/readiness");
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(
            jdbc.queryForObject(
                "select ready from app.infrastructure_status where id=1", Boolean.class))
        .isTrue();
    assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo("app_web");
  }

  @Test
  void unknownApiIsClosedWithProblemJson() throws Exception {
    var response = get("/api/v1/projects");
    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.headers().firstValue("content-type").orElse(""))
        .contains("application/problem+json");
    assertThat(response.body())
        .contains("AUTHENTICATION_REQUIRED")
        .doesNotContain("exception", "password");
  }

  @Test
  void managementEndpointsStayPrivate() throws Exception {
    for (String path :
        new String[] {"/actuator", "/actuator/env", "/actuator/health", "/v3/api-docs"}) {
      assertThat(get(path).statusCode()).as(path).isEqualTo(401);
    }
  }

  @Test
  void responsesCarryFreshRequestIdAndNoStore() throws Exception {
    var first = get("/api/v1/unknown");
    var second = get("/api/v1/unknown");
    var id = first.headers().firstValue("x-request-id").orElseThrow();
    assertThat(UUID.fromString(id)).isNotNull();
    assertThat(second.headers().firstValue("x-request-id").orElseThrow()).isNotEqualTo(id);
    assertThat(first.headers().firstValue("cache-control").orElse("")).contains("no-store");
    assertThat(first.body()).contains(id);
  }

  @Test
  void runtimeCannotCreateDatabaseObjectsOrAlterMarker() throws Exception {
    try (var connection =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(), "app_web", PostgresFixture.WEB_PASSWORD)) {
      for (String sql :
          new String[] {
            "create schema forbidden",
            "create table app.forbidden(id int)",
            "create temp table forbidden(id int)",
            "update app.infrastructure_status set ready=false",
            "truncate app.infrastructure_status"
          }) {
        assertThatThrownBy(() -> connection.createStatement().execute(sql))
            .as(sql)
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("42501");
      }
    }
  }

  @Test
  void tenantContextIsLocalToOneConnectionAndTransaction() {
    UUID actor = UUID.randomUUID(), organization = UUID.randomUUID();
    tenant.execute(
        actor,
        organization,
        () -> {
          assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo("app_web");
          assertThat(
                  jdbc.queryForObject("select current_setting('app.actor_user_id')", String.class))
              .isEqualTo(actor.toString());
          assertThat(
                  jdbc.queryForObject(
                      "select current_setting('app.organization_id')", String.class))
              .isEqualTo(organization.toString());
          return null;
        });
    assertThat(
            jdbc.queryForObject(
                "select nullif(current_setting('app.organization_id', true),'')", String.class))
        .isNull();
  }

  @Test
  void rollbackAndNextTenantDoNotLeakContext() {
    assertThatThrownBy(
            () ->
                tenant.execute(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    () -> {
                      throw new IllegalArgumentException("intentional rollback");
                    }))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("intentional rollback");
    assertThat(
            jdbc.queryForObject(
                "select nullif(current_setting('app.actor_user_id',true),'')", String.class))
        .isNull();
    UUID next = UUID.randomUUID();
    assertThat(
            tenant.execute(
                UUID.randomUUID(),
                next,
                () ->
                    jdbc.queryForObject(
                        "select current_setting('app.organization_id')", String.class)))
        .isEqualTo(next.toString());
  }
}
