package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest
class OrganizationSqlTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Autowired JdbcTemplate jdbc;
  UUID actor = UUID.randomUUID(),
      other = UUID.randomUUID(),
      a = UUID.randomUUID(),
      b = UUID.randomUUID();

  static Connection admin() throws Exception {
    return DriverManager.getConnection(
        PostgresFixture.POSTGRES.getJdbcUrl(),
        PostgresFixture.POSTGRES.getUsername(),
        PostgresFixture.POSTGRES.getPassword());
  }

  static Connection web() throws Exception {
    return DriverManager.getConnection(
        PostgresFixture.POSTGRES.getJdbcUrl(), "app_web", PostgresFixture.WEB_PASSWORD);
  }

  static void sql(Connection c, String sql) throws Exception {
    try (var s = c.createStatement()) {
      s.execute(sql);
    }
  }

  static long count(Connection c, String sql) throws Exception {
    try (var s = c.createStatement();
        var r = s.executeQuery(sql)) {
      r.next();
      return r.getLong(1);
    }
  }

  static void context(Connection c, UUID actor, UUID tenant) throws Exception {
    c.setAutoCommit(false);
    try (var s =
        c.prepareStatement(
            "select set_config('app.actor_user_id',?,true),set_config('app.organization_id',?,true)")) {
      s.setString(1, actor == null ? "" : actor.toString());
      s.setString(2, tenant == null ? "" : tenant.toString());
      s.execute();
    }
  }

  void seed() throws Exception {
    try (var c = admin()) {
      c.setAutoCommit(false);
      for (UUID u : List.of(actor, other))
        sql(
            c,
            "insert into identity.users(id,email,display_name,password_hash,email_verified) values ('"
                + u
                + "','"
                + u
                + "@example.test','SQL test','unused',true)");
      for (UUID org : List.of(a, b)) {
        sql(
            c,
            "insert into app.organizations(id,name,owner_user_id) values ('"
                + org
                + "','SQL organization','"
                + actor
                + "')");
        sql(
            c,
            "insert into app.memberships(organization_id,user_id,base_role) values ('"
                + org
                + "','"
                + actor
                + "','ADMIN')");
      }
      sql(
          c,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + a
              + "','"
              + other
              + "','MEMBER')");
      c.commit();
    }
  }

  @Test
  void schemaExistsAndRlsIsForcedForEveryTenantTable() throws Exception {
    assertThat(
            jdbc.queryForObject(
                "select to_regclass('app.organizations') is not null", Boolean.class))
        .isTrue();
    try (var c = web()) {
      try (var r = c.createStatement().executeQuery("select session_user,current_user")) {
        r.next();
        assertThat(r.getString(1)).isEqualTo("app_web");
        assertThat(r.getString(2)).isEqualTo("app_web");
      }
      assertThat(
              count(
                  c,
                  "select count(*) from pg_class where oid in ('app.organizations'::regclass,'app.memberships'::regclass,'app.audit_events'::regclass,'app.invitations'::regclass) and relrowsecurity and relforcerowsecurity and relowner<>current_user::regrole"))
          .isEqualTo(4);
      assertThat(
              count(
                  c,
                  "select count(*) from pg_roles where rolname=current_user and not rolsuper and not rolbypassrls and not rolinherit"))
          .isEqualTo(1);
    }
  }

  @Test
  void tenantContextAndDiscoveryDoNotGrantForeignRowsOrLocks() throws Exception {
    seed();
    try (var c = web()) {
      assertThat(count(c, "select count(*) from app.organizations")).isZero();
      context(c, other, null);
      assertThat(count(c, "select count(*) from app.organizations")).isEqualTo(1);
      assertThat(count(c, "select count(*) from (select id from app.organizations for share) x"))
          .isZero();
      c.rollback();
      context(c, other, a);
      assertThat(count(c, "select count(*) from app.organizations")).isEqualTo(1);
      assertThat(
              count(
                  c,
                  "select count(*) from (select id from app.organizations where id='"
                      + b
                      + "' for update) x"))
          .isZero();
      assertThat(
              count(
                  c,
                  "select count(*) from (select id from app.organizations where id='"
                      + a
                      + "' for share) x"))
          .isEqualTo(1);
      c.rollback();
      assertThat(count(c, "select count(*) from app.organizations")).isZero();
      context(c, null, a);
      assertThat(count(c, "select count(*) from app.memberships")).isZero();
      c.rollback();
      sql(c, "select set_config('app.actor_user_id','malformed',true)");
      assertThatThrownBy(() -> count(c, "select count(*) from app.organizations"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("22P02");
    }
  }

  @Test
  void crossTenantWritesAndImmutableColumnsFail() throws Exception {
    seed();
    for (String statement :
        List.of(
            "insert into app.memberships(organization_id,user_id,base_role) values ('"
                + b
                + "','"
                + other
                + "','MEMBER')",
            "update app.organizations set id='" + UUID.randomUUID() + "' where id='" + a + "'",
            "update app.memberships set organization_id='"
                + b
                + "' where organization_id='"
                + a
                + "'",
            "delete from app.organizations where id='" + a + "'",
            "select * from app.audit_events for share")) {
      try (var c = web()) {
        context(c, actor, a);
        assertThatThrownBy(() -> sql(c, statement))
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("42501");
      }
    }
  }

  @Test
  void shareRequiresUpdatePrivilegeAndPolicyEvenWhenSelectWorks() throws Exception {
    try (var admin = admin()) {
      sql(admin, "create table app.lock_probe(id uuid primary key,name text)");
      sql(admin, "insert into app.lock_probe values ('" + a + "','Probe')");
      sql(admin, "alter table app.lock_probe enable row level security");
      sql(admin, "alter table app.lock_probe force row level security");
      sql(admin, "create policy probe_select on app.lock_probe for select to app_web using (true)");
      sql(admin, "grant select on app.lock_probe to app_web");
      try {
        for (String mode : List.of("share", "update"))
          try (var c = web()) {
            assertThat(count(c, "select count(*) from app.lock_probe")).isEqualTo(1);
            assertThatThrownBy(() -> sql(c, "select * from app.lock_probe for " + mode))
                .isInstanceOf(SQLException.class)
                .extracting(e -> ((SQLException) e).getSQLState())
                .isEqualTo("42501");
          }
        sql(admin, "grant update(name) on app.lock_probe to app_web");
        for (String mode : List.of("share", "update"))
          try (var c = web()) {
            assertThat(
                    count(
                        c,
                        "select count(*) from (select * from app.lock_probe for " + mode + ") x"))
                .isZero();
          }
        sql(
            admin,
            "create policy probe_update on app.lock_probe for update to app_web using (false) with check (false)");
        try (var c = web()) {
          assertThat(count(c, "select count(*) from (select * from app.lock_probe for share) x"))
              .isZero();
        }
        sql(admin, "alter policy probe_update on app.lock_probe using (true) with check (true)");
        try (var c = web()) {
          assertThat(count(c, "select count(*) from (select * from app.lock_probe for share) x"))
              .isEqualTo(1);
        }
      } finally {
        sql(admin, "drop table app.lock_probe");
      }
    }
  }

  @Test
  void realShareLocksCoexistBlockUpdatesAndReleaseOnRollback() throws Exception {
    seed();
    try (var one = web();
        var two = web()) {
      context(one, actor, a);
      context(two, other, a);
      sql(one, "select id from app.organizations where id='" + a + "' for share");
      sql(two, "select id from app.organizations where id='" + a + "' for share");
      two.rollback();
      context(two, actor, a);
      assertThatThrownBy(
              () ->
                  sql(
                      two,
                      "select id from app.organizations where id='" + a + "' for update nowait"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("55P03");
      two.rollback();
      one.rollback();
      context(two, actor, a);
      sql(two, "select id from app.organizations where id='" + a + "' for update nowait");
      two.commit();
      one.setReadOnly(true);
      context(one, actor, a);
      assertThatThrownBy(
              () -> sql(one, "select id from app.organizations where id='" + a + "' for share"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("25006");
    }
  }

  @Test
  void ownerForeignKeyIsTheOnlyDeferredKeyAndFailsAtRealCommit() throws Exception {
    seed();
    try (var c = web()) {
      assertThat(
              count(
                  c,
                  "select count(*) from pg_constraint where conname='fk_org_owner' and condeferrable and condeferred and confdeltype='a' and confupdtype='a'"))
          .isEqualTo(1);
      assertThat(
              count(
                  c,
                  "select count(*) from pg_constraint where conrelid='app.memberships'::regclass and contype='p' and not condeferrable"))
          .isEqualTo(1);
      context(c, actor, a);
      sql(
          c,
          "delete from app.memberships where organization_id='"
              + a
              + "' and user_id='"
              + actor
              + "'");
      assertThatThrownBy(c::commit)
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23503");
      c.rollback();
    }
    UUID orphan = UUID.randomUUID();
    try (var c = web()) {
      context(c, actor, orphan);
      sql(
          c,
          "insert into app.organizations(id,name,owner_user_id) values ('"
              + orphan
              + "','Orphan','"
              + actor
              + "')");
      assertThatThrownBy(c::commit)
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23503");
    }
  }

  @Test
  void deferredOwnerCreationImmediateCheckAndMultipleOwnership() throws Exception {
    seed();
    UUID fresh = UUID.randomUUID();
    try (var c = web()) {
      context(c, actor, fresh);
      sql(
          c,
          "insert into app.organizations(id,name,owner_user_id) values ('"
              + fresh
              + "','New','"
              + actor
              + "')");
      sql(c, "savepoint before_membership");
      assertThatThrownBy(() -> sql(c, "set constraints app.fk_org_owner immediate"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23503");
      sql(c, "rollback to savepoint before_membership");
      sql(
          c,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + fresh
              + "','"
              + actor
              + "','ADMIN')");
      sql(c, "set constraints app.fk_org_owner immediate");
      c.commit();
      context(c, actor, null);
      assertThat(count(c, "select count(*) from app.organizations")).isEqualTo(3);
    }
  }

  @Test
  void nullDuplicateAndOwnerFromAnotherTenantAreRejected() throws Exception {
    seed();
    try (var c = web()) {
      context(c, actor, a);
      assertThatThrownBy(
              () -> sql(c, "update app.organizations set owner_user_id=null where id='" + a + "'"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23502");
      c.rollback();
      context(c, actor, a);
      assertThatThrownBy(
              () ->
                  sql(
                      c,
                      "insert into app.memberships(organization_id,user_id,base_role) values ('"
                          + a
                          + "','"
                          + actor
                          + "','ADMIN')"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23505");
      c.rollback();
      context(c, actor, b);
      sql(c, "update app.organizations set owner_user_id='" + other + "' where id='" + b + "'");
      assertThatThrownBy(c::commit)
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23503");
      c.rollback();
      assertThat(
              count(
                  c,
                  "select count(*) from pg_constraint where conrelid in ('app.organizations'::regclass,'app.memberships'::regclass) and condeferrable"))
          .isEqualTo(1);
    }
  }

  @Test
  void foreignMutationAppendOnlyAuditAndMissingContextFailClosed() throws Exception {
    seed();
    try (var c = web()) {
      context(c, actor, a);
      assertThat(
              count(
                  c,
                  "with changed as(update app.organizations set name='Foreign' where id='"
                      + b
                      + "' returning id) select count(*) from changed"))
          .isZero();
      assertThat(
              count(
                  c,
                  "with changed as(delete from app.memberships where organization_id='"
                      + b
                      + "' returning user_id) select count(*) from changed"))
          .isZero();
      assertThatThrownBy(
              () ->
                  sql(
                      c,
                      "insert into app.audit_events(id,organization_id,actor_user_id,action) values ('"
                          + UUID.randomUUID()
                          + "','"
                          + b
                          + "','"
                          + actor
                          + "','FOREIGN')"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("42501");
      c.rollback();
      context(c, actor, a);
      sql(
          c,
          "insert into app.audit_events(id,organization_id,actor_user_id,action) values ('"
              + UUID.randomUUID()
              + "','"
              + a
              + "','"
              + actor
              + "','OWN')");
      c.commit();
      context(c, actor, null);
      assertThat(count(c, "select count(*) from app.audit_events")).isZero();
      assertThat(count(c, "select count(*) from app.invitations")).isZero();
      c.rollback();
      context(c, actor, a);
      sql(c, "select set_config('app.organization_id','invalid',true)");
      assertThatThrownBy(() -> count(c, "select count(*) from app.memberships"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("22P02");
      c.rollback();
      for (String statement :
          List.of(
              "update app.audit_events set action='TAMPER'",
              "delete from app.audit_events",
              "truncate app.audit_events")) {
        context(c, actor, a);
        assertThatThrownBy(() -> sql(c, statement))
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("42501");
        c.rollback();
      }
    }
  }
}
