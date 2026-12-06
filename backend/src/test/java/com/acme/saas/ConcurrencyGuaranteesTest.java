package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.identity.*;
import com.acme.saas.organizations.OrganizationService;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConcurrencyGuaranteesTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
    r.add("spring.datasource.hikari.maximum-pool-size", () -> 4);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired AccountService accounts;
  @Autowired OrganizationService organizations;
  UUID owner, target, second, org;
  String email;
  ApiBrowser o, t;

  @BeforeEach
  void setup() throws Exception {
    jdbc.update("delete from identity.rate_limit_buckets");
    owner = UUID.randomUUID();
    target = UUID.randomUUID();
    second = UUID.randomUUID();
    email = owner + "@example.test";
    for (UUID id : List.of(owner, target, second))
      jdbc.update(
          "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
          id,
          id + "@example.test",
          "Concurrency",
          encoder.encode("Correct-Horse-2026"));
    org = organizations.create(owner, "Concurrent org").id();
    try (var admin = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(
          admin,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + org
              + "','"
              + target
              + "','MEMBER'),('"
              + org
              + "','"
              + second
              + "','MEMBER')");
    }
    o = new ApiBrowser(port);
    t = new ApiBrowser(port);
    assertThat(o.login(email, "Correct-Horse-2026")).isEqualTo(200);
    assertThat(t.login(target + "@example.test", "Correct-Horse-2026")).isEqualTo(200);
  }

  String path() {
    return "/api/v1/organizations/" + org;
  }

  @FunctionalInterface
  interface Call {
    int run() throws Exception;
  }

  List<Integer> queued(String table, UUID row, Call first, Call next) throws Exception {
    try (var block = OrganizationSqlTest.web();
        var admin = OrganizationSqlTest.admin();
        var executor = Executors.newFixedThreadPool(2)) {
      OrganizationSqlTest.context(block, owner, org);
      try (var s = block.prepareStatement("select id from " + table + " where id=? for update")) {
        s.setObject(1, row);
        s.executeQuery().close();
      }
      var one = executor.submit(() -> first.run());
      var two = executor.submit(() -> next.run());
      try {
        SessionSecurityTest.awaitSql(
            admin,
            "select count(*)>=2 from pg_stat_activity where usename='app_web' and cardinality(pg_blocking_pids(pid))>0");
      } finally {
        block.commit();
      }
      return List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS));
    }
  }

  void ownerInvariant() throws Exception {
    try (var c = OrganizationSqlTest.admin()) {
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from app.organizations o join app.memberships m on m.organization_id=o.id and m.user_id=o.owner_user_id where o.id='"
                      + org
                      + "'"))
          .isEqualTo(1);
    }
  }

  @Test
  void simultaneousTransfersRecheckOwnerAfterWaiting() throws Exception {
    ApiBrowser otherOwner = new ApiBrowser(port);
    assertThat(otherOwner.login(email, "Correct-Horse-2026")).isEqualTo(200);
    var results =
        queued(
            "app.organizations",
            org,
            () ->
                o.json(
                        "POST",
                        path() + "/ownership-transfer",
                        Map.of("userId", target, "expectedVersion", 0))
                    .statusCode(),
            () ->
                otherOwner
                    .json(
                        "POST",
                        path() + "/ownership-transfer",
                        Map.of("userId", second, "expectedVersion", 0))
                    .statusCode());
    assertThat(results).containsExactlyInAnyOrder(200, 403);
    ownerInvariant();
  }

  @Test
  void transferAndTargetRemovalCannotCommitAnOrphan() throws Exception {
    var results =
        queued(
            "app.organizations",
            org,
            () ->
                o.json(
                        "POST",
                        path() + "/ownership-transfer",
                        Map.of("userId", target, "expectedVersion", 0))
                    .statusCode(),
            () -> o.json("DELETE", path() + "/members/" + target, null).statusCode());
    assertThat(results.equals(List.of(200, 409)) || results.equals(List.of(404, 204))).isTrue();
    ownerInvariant();
  }

  @Test
  void transferAndTargetDepartureCannotRemoveTheNewOwner() throws Exception {
    var results =
        queued(
            "app.organizations",
            org,
            () ->
                o.json(
                        "POST",
                        path() + "/ownership-transfer",
                        Map.of("userId", target, "expectedVersion", 0))
                    .statusCode(),
            () -> t.json("POST", path() + "/leave", null).statusCode());
    assertThat(results.equals(List.of(200, 409)) || results.equals(List.of(404, 204))).isTrue();
    ownerInvariant();
  }

  @Test
  void failedAuditRollsBackOwnerPointerVersionAndBaseRoles() throws Exception {
    try (var c = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(
          c,
          "create function app.test_transfer_failure() returns trigger language plpgsql as $$ begin if NEW.organization_id='"
              + org
              + "' and NEW.action='OWNERSHIP_TRANSFERRED' then raise exception 'test rollback' using errcode='23514'; end if; return NEW; end $$");
      OrganizationSqlTest.sql(
          c,
          "create trigger test_transfer_failure before insert on app.audit_events for each row execute function app.test_transfer_failure()");
      try {
        assertThat(
                o.json(
                        "POST",
                        path() + "/ownership-transfer",
                        Map.of("userId", target, "expectedVersion", 0))
                    .statusCode())
            .isEqualTo(409);
        assertThat(organizations.get(owner, org).ownerUserId()).isEqualTo(owner);
        assertThat(organizations.get(owner, org).version()).isZero();
        assertThat(
                OrganizationSqlTest.count(
                    c,
                    "select count(*) from app.memberships where organization_id='"
                        + org
                        + "' and user_id='"
                        + target
                        + "' and base_role='MEMBER'"))
            .isEqualTo(1);
      } finally {
        OrganizationSqlTest.sql(c, "drop trigger test_transfer_failure on app.audit_events");
        OrganizationSqlTest.sql(c, "drop function app.test_transfer_failure()");
      }
    }
  }

  @Test
  void concurrentResetConsumesOnceAndCreatesNoSession() throws Exception {
    accounts.request(email, "RESET");
    String token = AccountFlowTest.tokenFor(email, "RESET");
    var one = new ApiBrowser(port);
    one.refresh();
    var two = new ApiBrowser(port);
    two.refresh();
    var results =
        queued(
            "identity.users",
            owner,
            () ->
                one.json(
                        "POST",
                        "/api/v1/auth/reset-password",
                        Map.of("token", token, "password", "New-Password-2026"))
                    .statusCode(),
            () ->
                two.json(
                        "POST",
                        "/api/v1/auth/reset-password",
                        Map.of("token", token, "password", "Newer-Password-2026"))
                    .statusCode());
    assertThat(results).containsExactlyInAnyOrder(204, 400);
    assertThat(
            jdbc.queryForObject(
                "select security_version from identity.users where id=?", Long.class, owner))
        .isEqualTo(1);
    assertThat(o.json("GET", "/api/v1/me", null).statusCode()).isEqualTo(401);
  }

  @Test
  void concurrentResendsKeepOneCurrentTokenAndCancelPreviousGenerations() throws Exception {
    var one = new ApiBrowser(port);
    one.refresh();
    var two = new ApiBrowser(port);
    two.refresh();
    var results =
        queued(
            "identity.users",
            owner,
            () ->
                one.json("POST", "/api/v1/auth/forgot-password", Map.of("email", email))
                    .statusCode(),
            () ->
                two.json("POST", "/api/v1/auth/forgot-password", Map.of("email", email))
                    .statusCode());
    assertThat(results).containsExactly(202, 202);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.tokens where user_id=? and purpose='RESET' and state='PENDING'",
                Integer.class,
                owner))
        .isEqualTo(1);
    try (var c = OrganizationSqlTest.admin()) {
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from delivery.email_outbox e join identity.tokens t on t.id=e.reference_id where t.user_id='"
                      + owner
                      + "' and t.state='REVOKED' and e.state='CANCELLED' and e.payload is null"))
          .isEqualTo(1);
    }
  }

  @Test
  void resendAndConsumeSerializeWithoutRevalidatingAnOldGeneration() throws Exception {
    accounts.request(email, "RESET");
    String old = AccountFlowTest.tokenFor(email, "RESET");
    var one = new ApiBrowser(port);
    one.refresh();
    var two = new ApiBrowser(port);
    two.refresh();
    var results =
        queued(
            "identity.users",
            owner,
            () ->
                one.json("POST", "/api/v1/auth/forgot-password", Map.of("email", email))
                    .statusCode(),
            () ->
                two.json(
                        "POST",
                        "/api/v1/auth/reset-password",
                        Map.of("token", old, "password", "New-Password-2026"))
                    .statusCode());
    assertThat(results.getFirst()).isEqualTo(202);
    assertThat(results.getLast()).isIn(204, 400);
    assertThat(
            two.json(
                    "POST",
                    "/api/v1/auth/reset-password",
                    Map.of("token", old, "password", "Other-Password-2026"))
                .statusCode())
        .isEqualTo(400);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.tokens where user_id=? and purpose='RESET' and state='PENDING'",
                Integer.class,
                owner))
        .isEqualTo(1);
  }
}
