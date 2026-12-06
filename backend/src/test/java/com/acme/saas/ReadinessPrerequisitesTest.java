package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ReadinessPrerequisitesTest {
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

  @ParameterizedTest(name = "required runtime grant: {0}")
  @ValueSource(
      strings = {
        "SELECT ON identity.users",
        "INSERT(id) ON identity.auth_sessions",
        "UPDATE(revoked_at) ON identity.auth_sessions",
        "INSERT ON identity.spring_session_attributes",
        "UPDATE(name) ON app.organizations",
        "INSERT(base_role) ON app.memberships",
        "DELETE ON app.project_members",
        "UPDATE(status) ON app.tasks",
        "INSERT(payload) ON delivery.email_outbox",
        "USAGE ON SCHEMA delivery",
        "EXECUTE ON FUNCTION app.actor_id()"
      })
  void missingRuntimeGrantFailsReadinessButNotLiveness(String privilege) throws Exception {
    assertThat(status("readiness")).isEqualTo(200);
    try (var admin = OrganizationSqlTest.admin()) {
      try {
        OrganizationSqlTest.sql(admin, "REVOKE " + privilege + " FROM app_web");
        assertThat(status("readiness")).isEqualTo(503);
        assertThat(status("liveness")).isEqualTo(200);
      } finally {
        OrganizationSqlTest.sql(admin, "GRANT " + privilege + " TO app_web");
      }
    }
    assertThat(status("readiness")).isEqualTo(200);
  }

  @Test
  void revokedLoginReadPrivilegeIsAnActualDirectAppWebFailure() throws Exception {
    try (var admin = OrganizationSqlTest.admin()) {
      try {
        OrganizationSqlTest.sql(admin, "REVOKE SELECT ON identity.users FROM app_web");
        try (var web =
            DriverManager.getConnection(
                PostgresFixture.POSTGRES.getJdbcUrl(), "app_web", PostgresFixture.WEB_PASSWORD)) {
          try (var roles = web.createStatement().executeQuery("SELECT session_user,current_user")) {
            roles.next();
            assertThat(roles.getString(1)).isEqualTo("app_web");
            assertThat(roles.getString(2)).isEqualTo("app_web");
          }
          assertThatThrownBy(
                  () ->
                      web.createStatement()
                          .executeQuery(
                              "SELECT id,password_hash,security_version FROM identity.users WHERE email='missing@example.test'"))
              .isInstanceOfSatisfying(
                  java.sql.SQLException.class,
                  failure -> assertThat(failure.getSQLState()).isEqualTo("42501"));
        }
        assertThat(status("readiness")).isEqualTo(503);
      } finally {
        OrganizationSqlTest.sql(admin, "GRANT SELECT ON identity.users TO app_web");
      }
    }
  }

  @Test
  void currentMigrationMustBeSuccessfullyApplied() throws Exception {
    assertThat(status("readiness")).isEqualTo(200);
    try (var admin = OrganizationSqlTest.admin()) {
      try {
        OrganizationSqlTest.sql(
            admin, "UPDATE migration.flyway_schema_history SET success=false WHERE version='008'");
        assertThat(status("readiness")).isEqualTo(503);
        assertThat(status("liveness")).isEqualTo(200);
      } finally {
        OrganizationSqlTest.sql(
            admin, "UPDATE migration.flyway_schema_history SET success=true WHERE version='008'");
      }
    }
    assertThat(status("readiness")).isEqualTo(200);
  }
}
