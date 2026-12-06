package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import java.sql.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InvitationFlowTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
    r.add("spring.datasource.hikari.maximum-pool-size", () -> 4);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  UUID owner, recipient, admin, other;
  String org;
  ApiBrowser o, r, a, x;

  @BeforeEach
  void setup() throws Exception {
    jdbc.update("delete from identity.rate_limit_buckets");
    owner = UUID.randomUUID();
    recipient = UUID.randomUUID();
    admin = UUID.randomUUID();
    other = UUID.randomUUID();
    for (UUID id : List.of(owner, recipient, admin, other))
      jdbc.update(
          "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
          id,
          id + "@example.test",
          "Invitation test",
          encoder.encode("Correct-Horse-2026"));
    o = browser(owner);
    r = browser(recipient);
    a = browser(admin);
    x = browser(other);
    var response = o.json("POST", "/api/v1/organizations", Map.of("name", "Invite workspace"));
    assertThat(response.statusCode()).isEqualTo(201);
    org = ApiBrowser.JSON.readTree(response.body()).path("id").asText();
    try (var c = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(
          c,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + org
              + "','"
              + admin
              + "','ADMIN')");
    }
  }

  ApiBrowser browser(UUID user) throws Exception {
    var b = new ApiBrowser(port);
    assertThat(b.login(user + "@example.test", "Correct-Horse-2026")).isEqualTo(200);
    return b;
  }

  String path() {
    return "/api/v1/organizations/" + org + "/invitations";
  }

  String invite(UUID user, String role) throws Exception {
    var response = o.json("POST", path(), Map.of("email", user + "@example.test", "role", role));
    assertThat(response.statusCode()).isEqualTo(201);
    return ApiBrowser.JSON.readTree(response.body()).path("id").asText();
  }

  static String token(String id) throws Exception {
    try (var c = OrganizationSqlTest.admin()) {
      var s =
          c.prepareStatement(
              "select e.nonce,e.payload from delivery.email_outbox e join app.invitations i on i.id=e.reference_id and i.generation=e.generation where i.id=?");
      s.setObject(1, UUID.fromString(id));
      try (var row = s.executeQuery()) {
        assertThat(row.next()).isTrue();
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
            Cipher.DECRYPT_MODE,
            new SecretKeySpec(HexFormat.of().parseHex("22".repeat(32)), "AES"),
            new GCMParameterSpec(128, row.getBytes(1)));
        String text =
            ApiBrowser.JSON
                .readTree(
                    new String(
                        cipher.doFinal(row.getBytes(2)), java.nio.charset.StandardCharsets.UTF_8))
                .path("text")
                .asText();
        return text.substring(text.indexOf("#token=") + 7).strip();
      }
    }
  }

  @Test
  void invitationBindsVerifiedRecipientAndConsumesOnlyOnce() throws Exception {
    String id = invite(recipient, "MEMBER"), token = token(id);
    assertThat(x.json("POST", "/api/v1/invitations/accept", Map.of("token", token)).statusCode())
        .isEqualTo(400);
    assertThat(r.json("POST", "/api/v1/invitations/accept", Map.of("token", token)).statusCode())
        .isEqualTo(200);
    assertThat(r.json("GET", "/api/v1/me/organizations", null).body()).contains(org, "MEMBER");
    assertThat(r.json("POST", "/api/v1/invitations/accept", Map.of("token", token)).statusCode())
        .isEqualTo(400);
    var list = o.json("GET", path(), null);
    assertThat(list.body())
        .contains("ACCEPTED")
        .doesNotContain("tokenHash", "token_hash", "payload");
    assertThat(r.json("GET", path(), null).statusCode()).isEqualTo(403);
  }

  @Test
  void adminCannotIssueAdminInvitationAndExistingMemberKeepsRole() throws Exception {
    assertThat(
            a.json("POST", path(), Map.of("email", recipient + "@example.test", "role", "ADMIN"))
                .statusCode())
        .isEqualTo(403);
    assertThat(
            o.json("POST", path(), Map.of("email", recipient + "@example.test", "role", "OWNER"))
                .statusCode())
        .isEqualTo(400);
    String id = invite(admin, "MEMBER");
    assertThat(
            a.json("POST", "/api/v1/invitations/accept", Map.of("token", token(id))).statusCode())
        .isEqualTo(200);
    assertThat(a.json("GET", "/api/v1/organizations/" + org, null).body()).contains("ADMIN");
  }

  @Test
  void resendAndRevocationInvalidateOldLinksAndErasePayloads() throws Exception {
    String id = invite(recipient, "ADMIN"), old = token(id);
    assertThat(a.json("POST", path() + "/" + id + "/resend", null).statusCode()).isEqualTo(403);
    assertThat(o.json("POST", path() + "/" + id + "/resend", null).statusCode()).isEqualTo(202);
    String fresh = token(id);
    assertThat(fresh).isNotEqualTo(old);
    assertThat(r.json("POST", "/api/v1/invitations/accept", Map.of("token", old)).statusCode())
        .isEqualTo(400);
    assertThat(o.json("DELETE", path() + "/" + id, null).statusCode()).isEqualTo(204);
    assertThat(r.json("POST", "/api/v1/invitations/accept", Map.of("token", fresh)).statusCode())
        .isEqualTo(400);
    try (var c = OrganizationSqlTest.admin()) {
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from delivery.email_outbox where reference_id='"
                      + id
                      + "' and payload is not null"))
          .isZero();
    }
  }

  @Test
  void invalidTokenDoesNotWaitForOrganizationLock() throws Exception {
    invite(recipient, "MEMBER");
    try (var c = OrganizationSqlTest.web()) {
      OrganizationSqlTest.context(c, owner, UUID.fromString(org));
      OrganizationSqlTest.sql(
          c, "select id from app.organizations where id='" + org + "' for update");
      assertThat(
              r.json("POST", "/api/v1/invitations/accept", Map.of("token", "invalid-token"))
                  .statusCode())
          .isEqualTo(400);
      c.rollback();
    }
  }

  @Test
  void unauthorizedOrganizationsCannotAllocateRateLimitNamespaces() throws Exception {
    jdbc.update("delete from identity.rate_limit_buckets");
    for (int i = 0; i < 3; i++)
      assertThat(
              x.json(
                      "POST",
                      "/api/v1/organizations/" + UUID.randomUUID() + "/invitations",
                      Map.of("email", recipient + "@example.test", "role", "MEMBER"))
                  .statusCode())
          .isEqualTo(404);
    assertThat(
            jdbc.queryForObject("select count(*) from identity.rate_limit_buckets", Integer.class))
        .isZero();
  }

  @FunctionalInterface
  interface Call {
    int run() throws Exception;
  }

  List<Integer> race(Call first, Call second) throws Exception {
    try (var block = OrganizationSqlTest.web();
        var adminDb = OrganizationSqlTest.admin();
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
      OrganizationSqlTest.context(block, owner, UUID.fromString(org));
      OrganizationSqlTest.sql(
          block, "select id from app.organizations where id='" + org + "' for update");
      var one = executor.submit(() -> first.run());
      var two = executor.submit(() -> second.run());
      try {
        SessionSecurityTest.awaitSql(
            adminDb,
            "select count(*)>=2 from pg_stat_activity where usename='app_web' and cardinality(pg_blocking_pids(pid))>0");
      } finally {
        block.commit();
      }
      return List.of(
          one.get(10, java.util.concurrent.TimeUnit.SECONDS),
          two.get(10, java.util.concurrent.TimeUnit.SECONDS));
    }
  }

  long recipientMembership() throws Exception {
    try (var c = OrganizationSqlTest.admin()) {
      return OrganizationSqlTest.count(
          c,
          "select count(*) from app.memberships where organization_id='"
              + org
              + "' and user_id='"
              + recipient
              + "'");
    }
  }

  @Test
  void twoAcceptancesConsumeExactlyOnceAfterObservableLockWaits() throws Exception {
    String id = invite(recipient, "MEMBER"), raw = token(id);
    var otherBrowser = browser(recipient);
    var results =
        race(
            () -> r.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode(),
            () ->
                otherBrowser
                    .json("POST", "/api/v1/invitations/accept", Map.of("token", raw))
                    .statusCode());
    assertThat(results).containsExactlyInAnyOrder(200, 400);
    assertThat(recipientMembership()).isEqualTo(1);
    try (var c = OrganizationSqlTest.admin()) {
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from app.audit_events where organization_id='"
                      + org
                      + "' and target_id='"
                      + id
                      + "' and action='INVITATION_ACCEPTED'"))
          .isEqualTo(1);
    }
  }

  @Test
  void acceptanceAndRevocationRevalidateUnderTheSameOrganizationLock() throws Exception {
    String id = invite(recipient, "MEMBER"), raw = token(id);
    var results =
        race(
            () -> r.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode(),
            () -> o.json("DELETE", path() + "/" + id, null).statusCode());
    assertThat(results.equals(List.of(200, 409)) || results.equals(List.of(400, 204))).isTrue();
    assertThat(recipientMembership()).isEqualTo(results.getFirst() == 200 ? 1 : 0);
    assertThat(r.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode())
        .isEqualTo(400);
  }

  @Test
  void acceptanceAndResendCannotAuthorizeTheOldGenerationTwice() throws Exception {
    String id = invite(recipient, "MEMBER"), raw = token(id);
    var results =
        race(
            () -> r.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode(),
            () -> o.json("POST", path() + "/" + id + "/resend", null).statusCode());
    assertThat(results.equals(List.of(200, 409)) || results.equals(List.of(400, 202))).isTrue();
    assertThat(recipientMembership()).isEqualTo(results.getFirst() == 200 ? 1 : 0);
    assertThat(r.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode())
        .isEqualTo(400);
    if (results.getLast() == 202)
      assertThat(
              r.json("POST", "/api/v1/invitations/accept", Map.of("token", token(id))).statusCode())
          .isEqualTo(200);
    try (var c = OrganizationSqlTest.admin()) {
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from delivery.email_outbox where reference_id='"
                      + id
                      + "' and payload is not null"))
          .isZero();
    }
  }

  @Test
  void directAppWebLookupExceptionIsHashRecipientBoundAndCannotLockOrWrite() throws Exception {
    String id = invite(recipient, "MEMBER"),
        raw = token(id),
        hash = java.util.HexFormat.of().formatHex(com.acme.saas.identity.AccountService.hash(raw));
    try (var c = OrganizationSqlTest.web()) {
      OrganizationSqlTest.context(c, recipient, null);
      assertThat(OrganizationSqlTest.count(c, "select count(*) from app.invitations")).isZero();
      OrganizationSqlTest.sql(c, "select set_config('app.invitation_hash','" + hash + "',true)");
      assertThat(
              OrganizationSqlTest.count(
                  c, "select count(*) from app.invitations where id='" + id + "'"))
          .isEqualTo(1);
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from (select id from app.invitations where id='"
                      + id
                      + "' for update) x"))
          .isZero();
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "with changed as(update app.invitations set state='REVOKED' where id='"
                      + id
                      + "' returning id) select count(*) from changed"))
          .isZero();
      c.rollback();
      OrganizationSqlTest.context(c, other, null);
      OrganizationSqlTest.sql(c, "select set_config('app.invitation_hash','" + hash + "',true)");
      assertThat(
              OrganizationSqlTest.count(
                  c, "select count(*) from app.invitations where id='" + id + "'"))
          .isZero();
      c.rollback();
      OrganizationSqlTest.context(c, owner, UUID.randomUUID());
      assertThat(
              OrganizationSqlTest.count(
                  c, "select count(*) from app.invitations where id='" + id + "'"))
          .isZero();
      c.rollback();
      OrganizationSqlTest.context(c, owner, UUID.fromString(org));
      assertThatThrownBy(
              () ->
                  OrganizationSqlTest.sql(
                      c,
                      "update app.invitations set organization_id='"
                          + UUID.randomUUID()
                          + "' where id='"
                          + id
                          + "'"))
          .isInstanceOf(java.sql.SQLException.class)
          .extracting(e -> ((java.sql.SQLException) e).getSQLState())
          .isEqualTo("42501");
      c.rollback();
      OrganizationSqlTest.context(c, owner, UUID.fromString(org));
      assertThatThrownBy(
              () -> OrganizationSqlTest.sql(c, "delete from app.invitations where id='" + id + "'"))
          .isInstanceOf(java.sql.SQLException.class)
          .extracting(e -> ((java.sql.SQLException) e).getSQLState())
          .isEqualTo("42501");
      c.rollback();
      assertThat(OrganizationSqlTest.count(c, "select count(*) from app.invitations")).isZero();
    }
  }
}
