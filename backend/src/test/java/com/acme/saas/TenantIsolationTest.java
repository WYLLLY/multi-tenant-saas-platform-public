package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.acme.saas.platform.tenant.TenantTransactionExecutor;
import jakarta.persistence.EntityManager;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
class TenantIsolationTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry properties) {
    PostgresFixture.configure(properties);
  }

  @Autowired TenantTransactionExecutor tenant;
  @Autowired JdbcTemplate jdbc;
  @Autowired EntityManager entityManager;

  @BeforeEach
  void probe() throws Exception {
    try (var connection =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(),
            "app_migrator",
            PostgresFixture.MIGRATOR_PASSWORD)) {
      var sql = connection.createStatement();
      sql.execute(
          "create table if not exists app.tenant_probe(id uuid primary key, organization_id uuid not null)");
      sql.execute("alter table app.tenant_probe enable row level security");
      sql.execute("alter table app.tenant_probe force row level security");
      sql.execute("grant select, insert, update, delete on app.tenant_probe to app_web");
      sql.execute("drop policy if exists scope on app.tenant_probe");
      sql.execute(
          "create policy scope on app.tenant_probe to app_web using (organization_id = nullif(current_setting('app.organization_id',true),'')::uuid and nullif(current_setting('app.actor_user_id',true),'')::uuid is not null) with check (organization_id = nullif(current_setting('app.organization_id',true),'')::uuid and nullif(current_setting('app.actor_user_id',true),'')::uuid is not null)");
    }
  }

  @Test
  void nativeJpaAndJdbcShareContextAndRlsResetsAfterCommitAndRollback() {
    UUID actor = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
    tenant.execute(
        actor,
        a,
        () -> {
          jdbc.update("insert into app.tenant_probe values (?,?)", UUID.randomUUID(), a);
          var jpa =
              entityManager
                  .createNativeQuery("select current_setting('app.organization_id')")
                  .getSingleResult();
          assertThat(jpa.toString()).isEqualTo(a.toString());
          assertThat(jdbc.queryForObject("select count(*) from app.tenant_probe", Integer.class))
              .isEqualTo(1);
          return null;
        });
    assertThat(jdbc.queryForObject("select count(*) from app.tenant_probe", Integer.class))
        .isZero();
    tenant.execute(
        actor,
        b,
        () -> {
          assertThat(jdbc.queryForObject("select count(*) from app.tenant_probe", Integer.class))
              .isZero();
          return null;
        });
    assertThatThrownBy(
            () ->
                tenant.execute(
                    actor,
                    a,
                    () -> {
                      jdbc.update(
                          "insert into app.tenant_probe values (?,?)", UUID.randomUUID(), a);
                      throw new IllegalStateException("rollback");
                    }))
        .hasMessage("rollback");
    tenant.execute(
        actor,
        a,
        () -> {
          assertThat(jdbc.queryForObject("select count(*) from app.tenant_probe", Integer.class))
              .isEqualTo(1);
          return null;
        });
  }

  @Test
  void nestedTenantTransactionIsRejectedBeforeChangingContext() {
    UUID actor = UUID.randomUUID(), a = UUID.randomUUID();
    tenant.execute(
        actor,
        a,
        () -> {
          assertThatThrownBy(() -> tenant.execute(actor, UUID.randomUUID(), () -> null))
              .isInstanceOf(IllegalStateException.class)
              .hasMessageContaining("outer transaction");
          assertThat(
                  jdbc.queryForObject(
                      "select current_setting('app.organization_id')", String.class))
              .isEqualTo(a.toString());
          return null;
        });
  }
}
