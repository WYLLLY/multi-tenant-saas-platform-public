package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.identity.*;
import com.acme.saas.mail.*;
import com.acme.saas.organizations.*;
import com.acme.saas.platform.recovery.RecoveryOperations;
import com.acme.saas.projects.ProjectService;
import java.nio.file.Path;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.*;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RecoveryRestoreTest {
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(
              DockerImageName.parse(
                      "postgres:18-alpine@sha256:123b17998ccaf47e53b502e8c6a1e79afd8f579c6f3eec83c563da026f957395")
                  .asCompatibleSubstituteFor("postgres"))
          .withDatabaseName("recovery_test")
          .withUsername("test_admin")
          .withPassword("disposable-admin-test-only")
          .withEnv("APP_WEB_PASSWORD", PostgresFixture.WEB_PASSWORD)
          .withEnv("APP_MIGRATOR_PASSWORD", PostgresFixture.MIGRATOR_PASSWORD)
          .withEnv("APP_MAILER_PASSWORD", "disposable-mailer-test-only")
          .withCopyFileToContainer(
              MountableFile.forHostPath(Path.of("../infra/postgres/01-roles.sh"), 0755),
              "/docker-entrypoint-initdb.d/01-roles.sh");

  static {
    PG.start();
  }

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry p) {
    p.add("spring.datasource.url", PG::getJdbcUrl);
    p.add("spring.datasource.password", () -> PostgresFixture.WEB_PASSWORD);
    p.add("spring.datasource.hikari.maximum-pool-size", () -> 1);
    p.add("spring.flyway.enabled", () -> true);
    p.add("spring.flyway.url", PG::getJdbcUrl);
    p.add("spring.flyway.password", () -> PostgresFixture.MIGRATOR_PASSWORD);
    p.add("app.session.secure", () -> false);
    p.add("app.session.cookie-name", () -> "SAAS_TEST_SESSION");
    p.add("app.rate-limit-key", () -> "11".repeat(32));
    p.add("app.mail.key", () -> "22".repeat(32));
    p.add("app.mail.key-id", () -> "test-v1");
    p.add("app.mail.worker-enabled", () -> false);
    p.add("app.maintenance.enabled", () -> false);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired com.zaxxer.hikari.HikariDataSource pool;
  @Autowired PasswordEncoder encoder;
  @Autowired IdentityService identity;
  @Autowired AccountService accounts;
  @Autowired OrganizationService organizations;
  @Autowired ProjectService projects;
  @Autowired InvitationService invitations;
  UUID owner, next, removed, org, project, task;

  Connection admin() throws Exception {
    return DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
  }

  void sql(Connection c, String sql) throws Exception {
    try (var s = c.createStatement()) {
      s.execute(sql);
    }
  }

  @BeforeEach
  void fixtures() throws Exception {
    try (var c = admin()) {
      sql(
          c,
          "alter role app_web login; alter role app_mailer login; truncate identity.users cascade; truncate identity.spring_session cascade; truncate delivery.email_outbox; truncate identity.rate_limit_buckets");
    }
    pool.getHikariPoolMXBean().softEvictConnections();
    Awaitility.await()
        .ignoreExceptions()
        .atMost(Duration.ofSeconds(10))
        .until(() -> jdbc.queryForObject("select 1", Integer.class) == 1);
    owner = UUID.randomUUID();
    next = UUID.randomUUID();
    removed = UUID.randomUUID();
    for (UUID id : List.of(owner, next, removed))
      jdbc.update(
          "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
          id,
          id + "@example.test",
          "Recovery test",
          encoder.encode("Before-Backup-2026!"));
    org = organizations.create(owner, "Recovery workspace").id();
    try (var c = admin()) {
      sql(
          c,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + org
              + "','"
              + next
              + "','ADMIN'),('"
              + org
              + "','"
              + removed
              + "','MEMBER')");
    }
    project = projects.create(owner, org, "Recovery project", "").id();
    projects.add(owner, org, project, next);
    projects.add(owner, org, project, removed);
    task = UUID.randomUUID();
    try (var c = admin()) {
      sql(
          c,
          "insert into app.tasks(id,organization_id,project_id,title,assignee_user_id) values ('"
              + task
              + "','"
              + org
              + "','"
              + project
              + "','Retained task','"
              + removed
              + "')");
    }
  }

  void awaitReleasedRuntimePool() {
    pool.getHikariPoolMXBean().softEvictConnections();
    // Unlike the operator workflow, these fixtures retain their existing web process.
    // Observe pool recovery before authorization; never retry the401 assertions.
    Awaitility.await()
        .ignoreExceptions()
        .atMost(Duration.ofSeconds(15))
        .until(() -> jdbc.queryForObject("select 1", Integer.class) == 1);
  }

  @AfterEach
  void reopenForFixtureCleanup() throws Exception {
    try (var c = admin()) {
      sql(c, "alter role app_web login; alter role app_mailer login");
    }
  }

  String deliver() {
    return deliver("Reset your password");
  }

  String deliver(String subject) {
    AtomicReference<String> text = new AtomicReference<>();
    var sender =
        (org.springframework.mail.MailSender)
            (messages) -> {
              for (var message : messages)
                if (message.getSubject().equals(subject)) text.set(message.getText());
            };
    var worker =
        new OutboxWorker(
            new DriverManagerDataSource(
                PG.getJdbcUrl(), "app_mailer", "disposable-mailer-test-only"),
            sender,
            "22".repeat(32),
            "test-v1",
            "noreply@example.test");
    for (int i = 0; i < 10 && text.get() == null && worker.processOne(); i++) {}
    assertThat(text.get()).isNotNull();
    return text.get().split("#token=")[1].strip();
  }

  String proof(Connection c) throws Exception {
    return RecoveryOperations.snapshot(c);
  }

  int operator(String action, String proof, String sha, Instant backup) throws Exception {
    var builder =
        new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp",
            System.getProperty("java.class.path"),
            "com.acme.saas.platform.recovery.RecoveryMain",
            action,
            "-",
            sha,
            backup.toString());
    builder.environment().put("OPERATOR_DATABASE_URL", PG.getJdbcUrl());
    builder.environment().put("OPERATOR_DB_USER", PG.getUsername());
    builder.environment().put("OPERATOR_DB_PASSWORD", PG.getPassword());
    var process = builder.start();
    try (var input = process.getOutputStream()) {
      input.write(proof.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    boolean exited = process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS);
    if (!exited) process.destroyForcibly();
    assertThat(exited).isTrue();
    String output =
        new String(
            process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    String error =
        new String(
            process.getErrorStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
    assertThat(output + error).doesNotContain(PG.getPassword());
    assertThat(process.exitValue()).as(error).isZero();
    return process.exitValue();
  }

  String digest(String proof) throws Exception {
    return HexFormat.of()
        .formatHex(
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(proof.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }

  void quarantine(Connection c) throws Exception {
    sql(c, "alter role app_web nologin; alter role app_mailer nologin");
    sql(
        c,
        "select pg_terminate_backend(pid) from pg_stat_activity where usename in ('app_web','app_mailer') and pid<>pg_backend_pid()");
  }

  @Test
  void realBackupRestoreCannotResurrectCredentialsSessionsTokensOrRevokedAccess() throws Exception {
    var browser = new ApiBrowser(port);
    assertThat(browser.login(owner + "@example.test", "Before-Backup-2026!")).isEqualTo(200);
    accounts.request(owner + "@example.test", "RESET");
    invitations.create(owner, org, "pending@example.test", "MEMBER");
    assertThat(
            PG.execInContainer(
                    "pg_dump",
                    "-U",
                    "test_admin",
                    "-Fc",
                    "-f",
                    "/tmp/restore-test.dump",
                    "recovery_test")
                .getExitCode())
        .isZero();
    Instant backup = Instant.now();
    String oldToken = deliver();
    accounts.consume(oldToken, "Changed-After-Backup-2026!", "RESET");
    organizations.transfer(owner, org, next, organizations.get(owner, org).version());
    organizations.remove(next, org, removed);
    String evidence;
    try (var c = admin()) {
      evidence = proof(c);
      quarantine(c);
    }
    assertThat(
            PG.execInContainer(
                    "pg_restore",
                    "-U",
                    "test_admin",
                    "--clean",
                    "--if-exists",
                    "-d",
                    "recovery_test",
                    "/tmp/restore-test.dump")
                .getExitCode())
        .isZero();
    assertThat(browser.json("GET", "/api/v1/me", null).statusCode()).isEqualTo(503);
    try (var c = admin()) {
      assertThat(operator("reconcile", evidence, digest(evidence), backup)).isZero();
      assertThat(
              new JdbcTemplate(
                      new org.springframework.jdbc.datasource.SingleConnectionDataSource(c, true))
                  .queryForObject("select count(*) from identity.auth_sessions", Long.class))
          .isZero();
      assertThat(operator("release", evidence, digest(evidence), backup)).isZero();
    }
    awaitReleasedRuntimePool();
    assertThat(browser.json("GET", "/api/v1/me", null).statusCode()).isEqualTo(401);
    assertThat(new ApiBrowser(port).login(owner + "@example.test", "Before-Backup-2026!"))
        .isEqualTo(401);
    assertThat(new ApiBrowser(port).login(owner + "@example.test", "Changed-After-Backup-2026!"))
        .isEqualTo(401);
    assertThatThrownBy(() -> accounts.consume(oldToken, "Old-Token-Reuse-2026!", "RESET"))
        .isInstanceOf(com.acme.saas.platform.web.ApiFailure.class);
    assertThat(organizations.get(next, org).ownerUserId()).isEqualTo(next);
    assertThatThrownBy(() -> projects.get(removed, org, project))
        .isInstanceOf(com.acme.saas.platform.web.ApiFailure.class);
    try (var c = admin()) {
      var a =
          new JdbcTemplate(
              new org.springframework.jdbc.datasource.SingleConnectionDataSource(c, true));
      assertThat(
              a.queryForObject(
                  "select count(*) from identity.tokens where state='PENDING'", Long.class))
          .isZero();
      assertThat(
              a.queryForObject(
                  "select count(*) from app.invitations where state='PENDING'", Long.class))
          .isZero();
      assertThat(
              a.queryForObject(
                  "select count(*) from delivery.email_outbox where payload is not null or nonce is not null or key_id is not null or state in ('PENDING','PROCESSING')",
                  Long.class))
          .isZero();
      assertThat(
              a.queryForObject(
                  "select assignee_user_id from app.tasks where id=?", UUID.class, task))
          .isNull();
    }
    accounts.request(owner + "@example.test", "RESET");
    accounts.consume(deliver(), "Recovered-Portfolio-2026!", "RESET");
    assertThat(new ApiBrowser(port).login(owner + "@example.test", "Recovered-Portfolio-2026!"))
        .isEqualTo(200);
  }

  @Test
  void incompleteOrUnapprovedEvidenceNeverEnablesRuntimeRoles() throws Exception {
    try (var c = admin()) {
      String p = proof(c);
      quarantine(c);
      assertThatThrownBy(() -> RecoveryOperations.reconcile(c, p, "00".repeat(32), Instant.EPOCH))
          .isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(
              () ->
                  RecoveryOperations.reconcile(
                      c,
                      p.replace(next.toString(), UUID.randomUUID().toString()),
                      digest(p),
                      Instant.EPOCH))
          .isInstanceOf(IllegalStateException.class);
      var tree = JsonMapper.builder().build().readTree(p);
      ((tools.jackson.databind.node.ObjectNode) tree).putArray("memberships");
      String bad = tree.toString();
      assertThatThrownBy(() -> RecoveryOperations.reconcile(c, bad, digest(bad), Instant.EPOCH))
          .isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(() -> RecoveryOperations.release(c, p, digest(p), Instant.EPOCH))
          .isInstanceOf(IllegalStateException.class);
      var a =
          new JdbcTemplate(
              new org.springframework.jdbc.datasource.SingleConnectionDataSource(c, true));
      assertThat(
              a.queryForObject(
                  "select count(*) from pg_roles where rolname in ('app_web','app_mailer') and rolcanlogin",
                  Long.class))
          .isZero();
    }
  }

  @Test
  void reconciliationRequiresQuarantineAndFreshEvidence() throws Exception {
    try (var c = admin()) {
      String p = proof(c);
      assertThatThrownBy(() -> RecoveryOperations.reconcile(c, p, digest(p), Instant.EPOCH))
          .isInstanceOf(IllegalStateException.class);
      quarantine(c);
      assertThatThrownBy(
              () -> RecoveryOperations.reconcile(c, p, digest(p), Instant.now().plusSeconds(30)))
          .isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void snapshotContainsCompleteAclWithoutCredentialsOrEmailPayloads() throws Exception {
    try (var c = admin()) {
      String p = RecoveryOperations.snapshot(c);
      var tree = JsonMapper.builder().build().readTree(p);
      assertThat(tree.path("users").size()).isEqualTo(3);
      assertThat(tree.path("memberships").size()).isEqualTo(3);
      assertThat(tree.path("collaborators").size()).isEqualTo(3);
      assertThat(p).doesNotContain("password", "email", "payload", "token", "key_id");
    }
  }

  @Test
  void releaseRejectsRoleMembershipAndCatalogDrift() throws Exception {
    for (String[] drift :
        List.of(
            new String[] {"grant app_migrator to app_web", "revoke app_migrator from app_web"},
            new String[] {"alter role app_web createrole", "alter role app_web nocreaterole"},
            new String[] {
              "create policy unsafe_recovery on app.tasks for select to app_web using(true)",
              "drop policy unsafe_recovery on app.tasks"
            },
            new String[] {
              "grant update(organization_id) on app.tasks to app_web",
              "revoke update(organization_id) on app.tasks from app_web"
            },
            new String[] {
              "drop index identity.identity_token_current;create index identity_token_current on identity.tokens(user_id,purpose) where state='PENDING'",
              "drop index identity.identity_token_current;create unique index identity_token_current on identity.tokens(user_id,purpose) where state='PENDING'"
            },
            new String[] {
              "alter table app.organizations alter constraint fk_org_owner not deferrable",
              "alter table app.organizations alter constraint fk_org_owner deferrable initially deferred"
            },
            new String[] {
              "alter table app.memberships drop constraint memberships_base_role_check;alter table app.memberships add constraint memberships_base_role_check check(base_role in ('ADMIN','MEMBER','OWNER'))",
              "alter table app.memberships drop constraint memberships_base_role_check;alter table app.memberships add constraint memberships_base_role_check check(base_role in ('ADMIN','MEMBER'))"
            })) {
      try (var c = admin()) {
        String p = proof(c);
        quarantine(c);
        RecoveryOperations.reconcile(c, p, digest(p), Instant.EPOCH);
        try {
          sql(c, drift[0]);
          assertThatThrownBy(() -> RecoveryOperations.release(c, p, digest(p), Instant.EPOCH))
              .as(drift[0])
              .isInstanceOf(IllegalStateException.class);
        } finally {
          sql(c, drift[1]);
          sql(c, "alter role app_web login;alter role app_mailer login");
        }
      }
    }
  }

  @Test
  void unverifiedRestoredAccountMustVerifyEmailBeforeChoosingNewCredentials() throws Exception {
    jdbc.update("update identity.users set email_verified=false where id=?", owner);
    try (var c = admin()) {
      String p = proof(c);
      quarantine(c);
      RecoveryOperations.reconcile(c, p, digest(p), Instant.EPOCH);
      RecoveryOperations.release(c, p, digest(p), Instant.EPOCH);
    }
    awaitReleasedRuntimePool();
    assertThat(new ApiBrowser(port).login(owner + "@example.test", "Before-Backup-2026!"))
        .isEqualTo(401);
    accounts.request(owner + "@example.test", "VERIFICATION");
    accounts.consume(deliver("Verify your email"), "Reverified-Portfolio-2026!", "VERIFICATION");
    assertThat(new ApiBrowser(port).login(owner + "@example.test", "Reverified-Portfolio-2026!"))
        .isEqualTo(200);
  }

  @Test
  void lateReconciliationFailureRollsBackAllSecurityWritesAndKeepsQuarantine() throws Exception {
    var principal = identity.authenticate(owner + "@example.test", "Before-Backup-2026!");
    try (var c = admin()) {
      sql(
          c,
          "create function identity.test_restore_failure() returns trigger language plpgsql as $$begin raise exception 'fixture rollback';end$$;create trigger test_restore_failure before insert on identity.security_events for each row execute function identity.test_restore_failure()");
      String p = proof(c);
      var a =
          new JdbcTemplate(
              new org.springframework.jdbc.datasource.SingleConnectionDataSource(c, true));
      String before =
          a.queryForObject(
              "select password_hash from identity.users where id=?", String.class, owner);
      quarantine(c);
      try {
        assertThatThrownBy(() -> RecoveryOperations.reconcile(c, p, digest(p), Instant.EPOCH))
            .isInstanceOf(IllegalStateException.class);
        assertThat(
                a.queryForObject(
                    "select password_hash=? and not must_reset_password from identity.users where id=?",
                    Boolean.class,
                    before,
                    owner))
            .isTrue();
        assertThat(
                a.queryForObject(
                    "select count(*) from identity.auth_sessions where id=?",
                    Long.class,
                    principal.authSessionId()))
            .isEqualTo(1);
        assertThatThrownBy(() -> RecoveryOperations.release(c, p, digest(p), Instant.EPOCH))
            .isInstanceOf(IllegalStateException.class);
        assertThat(
                a.queryForObject(
                    "select count(*) from pg_roles where rolname in ('app_web','app_mailer') and rolcanlogin",
                    Long.class))
            .isZero();
      } finally {
        sql(
            c,
            "drop trigger test_restore_failure on identity.security_events;drop function identity.test_restore_failure()");
      }
    }
  }

  @Test
  void incomingRuntimeRoleMembershipCannotBypassQuarantine() throws Exception {
    try (var c = admin()) {
      String strayPassword = UUID.randomUUID().toString();
      sql(
          c,
          "create role recovery_stray login noinherit password '"
              + strayPassword
              + "';grant connect on database recovery_test to recovery_stray");
      String p = proof(c);
      quarantine(c);
      RecoveryOperations.reconcile(c, p, digest(p), Instant.EPOCH);
      sql(c, "grant app_web to recovery_stray");
      try {
        try (var stray =
            DriverManager.getConnection(PG.getJdbcUrl(), "recovery_stray", strayPassword)) {
          sql(stray, "set role app_web");
          try (var s = stray.createStatement();
              var r = s.executeQuery("select count(*) from identity.users")) {
            r.next();
            assertThat(r.getInt(1)).isEqualTo(3);
          }
        }
        assertThatThrownBy(() -> RecoveryOperations.release(c, p, digest(p), Instant.EPOCH))
            .isInstanceOf(IllegalStateException.class);
      } finally {
        sql(
            c,
            "revoke app_web from recovery_stray;revoke connect on database recovery_test from recovery_stray;drop role recovery_stray");
      }
    }
  }

  @Test
  void catalogFingerprintPreservesFunctionLiteralContents() throws Exception {
    try (var c = admin()) {
      sql(
          c,
          "create function app.catalog_literal() returns text language sql as $body$select $value$ARRAY['A'::character varying]::text[]$value$$body$");
      try {
        String p = proof(c);
        quarantine(c);
        RecoveryOperations.reconcile(c, p, digest(p), Instant.EPOCH);
        sql(
            c,
            "create or replace function app.catalog_literal() returns text language sql as $body$select $value$ARRAY['A'::character varying::text]$value$$body$");
        assertThatThrownBy(() -> RecoveryOperations.release(c, p, digest(p), Instant.EPOCH))
            .isInstanceOf(IllegalStateException.class);
      } finally {
        sql(c, "drop function app.catalog_literal()");
      }
    }
  }

  @Test
  void restorePreservesARevokedEmailVerificationFromCurrentEvidence() throws Exception {
    assertThat(
            PG.execInContainer(
                    "pg_dump",
                    "-U",
                    "test_admin",
                    "-Fc",
                    "-f",
                    "/tmp/verification.dump",
                    "recovery_test")
                .getExitCode())
        .isZero();
    Instant backup = Instant.now();
    jdbc.update(
        "update identity.users set email_verified=false,security_version=security_version+1 where id=?",
        owner);
    String p;
    try (var c = admin()) {
      p = proof(c);
      quarantine(c);
    }
    assertThat(
            PG.execInContainer(
                    "pg_restore",
                    "-U",
                    "test_admin",
                    "--clean",
                    "--if-exists",
                    "-d",
                    "recovery_test",
                    "/tmp/verification.dump")
                .getExitCode())
        .isZero();
    try (var c = admin()) {
      RecoveryOperations.reconcile(c, p, digest(p), backup);
      var a =
          new JdbcTemplate(
              new org.springframework.jdbc.datasource.SingleConnectionDataSource(c, true));
      assertThat(
              a.queryForObject(
                  "select email_verified from identity.users where id=?", Boolean.class, owner))
          .isFalse();
    }
  }

  @Test
  void releaseRejectsUnexpectedTriggerWiring() throws Exception {
    try (var c = admin()) {
      sql(
          c,
          "create function identity.catalog_test_trigger() returns trigger language plpgsql as $$begin return new;end$$");
      try {
        String p = proof(c);
        quarantine(c);
        RecoveryOperations.reconcile(c, p, digest(p), Instant.EPOCH);
        sql(
            c,
            "create trigger catalog_test_trigger before update on app.tasks for each row execute function identity.catalog_test_trigger()");
        try {
          assertThatThrownBy(() -> RecoveryOperations.release(c, p, digest(p), Instant.EPOCH))
              .isInstanceOf(IllegalStateException.class);
        } finally {
          sql(c, "drop trigger catalog_test_trigger on app.tasks");
        }
      } finally {
        sql(c, "drop function identity.catalog_test_trigger()");
      }
    }
  }
}
