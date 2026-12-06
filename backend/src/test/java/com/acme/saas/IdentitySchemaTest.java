package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
class IdentitySchemaTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Autowired JdbcTemplate jdbc;

  @Test
  void identitySchemaSupportsOneCurrentTokenAndImmutableSessionBinding() throws Exception {
    assertThat(
            jdbc.queryForObject("select to_regclass('identity.users') is not null", Boolean.class))
        .isTrue();
    assertThat(
            jdbc.queryForObject(
                "select to_regclass('identity.auth_sessions') is not null", Boolean.class))
        .isTrue();
    assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo("app_web");
    UUID user = UUID.randomUUID();
    jdbc.update(
        "insert into identity.users(id,email,display_name,password_hash) values (?,?,?,?)",
        user,
        user + "@example.test",
        "Test user",
        "schema-test-hash");
    UUID token = UUID.randomUUID();
    byte[] secondHash = new byte[32];
    secondHash[0] = 1;
    jdbc.update(
        "insert into identity.tokens(id,user_id,purpose,token_hash,generation,expires_at) values (?,?,'VERIFICATION',?,?,clock_timestamp()+interval '1 hour')",
        token,
        user,
        new byte[32],
        UUID.randomUUID());
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into identity.tokens(id,user_id,purpose,token_hash,generation,expires_at) values (?,?,'VERIFICATION',?,?,clock_timestamp()+interval '1 hour')",
                    UUID.randomUUID(),
                    user,
                    secondHash,
                    UUID.randomUUID()))
        .isInstanceOf(org.springframework.dao.DataAccessException.class)
        .satisfies(
            e ->
                assertThat(
                        ((SQLException)
                                ((org.springframework.dao.DataAccessException) e)
                                    .getMostSpecificCause())
                            .getSQLState())
                    .isEqualTo("23505"));
    UUID session = UUID.randomUUID();
    jdbc.update(
        "insert into identity.auth_sessions(id,user_id,security_version) values (?,?,0)",
        session,
        user);
    try (var web =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(), "app_web", PostgresFixture.WEB_PASSWORD)) {
      for (String sql :
          new String[] {
            "update identity.auth_sessions set security_version=1",
            "update identity.auth_sessions set expires_at=clock_timestamp()+interval '24 hours'",
            "truncate identity.auth_sessions",
            "delete from identity.security_events"
          }) {
        assertThatThrownBy(() -> web.createStatement().execute(sql))
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("42501");
      }
    }
    jdbc.update("update identity.tokens set state='REVOKED' where id=?", token);
    assertThat(
            jdbc.queryForObject(
                "select has_table_privilege(current_user,'identity.spring_session','SELECT') and has_table_privilege(current_user,'identity.spring_session','INSERT') and has_column_privilege(current_user,'identity.spring_session','session_id','UPDATE') and has_table_privilege(current_user,'identity.spring_session','DELETE')",
                Boolean.class))
        .isTrue();
  }
}
