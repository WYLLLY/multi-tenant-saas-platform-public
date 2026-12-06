package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrganizationApiTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  UUID owner, member, admin, outsider;
  String ownerEmail;
  ApiBrowser o, m, a, x;

  @BeforeEach
  void seed() throws Exception {
    jdbc.update("delete from identity.rate_limit_buckets");
    owner = UUID.randomUUID();
    member = UUID.randomUUID();
    admin = UUID.randomUUID();
    outsider = UUID.randomUUID();
    for (UUID id : List.of(owner, member, admin, outsider))
      jdbc.update(
          "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
          id,
          id + "@example.test",
          "Organization test",
          encoder.encode("Correct-Horse-2026"));
    o = browser(owner);
    m = browser(member);
    a = browser(admin);
    x = browser(outsider);
  }

  ApiBrowser browser(UUID user) throws Exception {
    var b = new ApiBrowser(port);
    assertThat(b.login(user + "@example.test", "Correct-Horse-2026")).isEqualTo(200);
    return b;
  }

  String create(String name) throws Exception {
    var r = o.json("POST", "/api/v1/organizations", Map.of("name", name));
    assertThat(r.statusCode()).isEqualTo(201);
    assertThat(r.headers().firstValue("Location")).isPresent();
    return ApiBrowser.JSON.readTree(r.body()).path("id").asText();
  }

  void memberships(String org) throws Exception {
    try (var c = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(
          c,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + org
              + "','"
              + member
              + "','MEMBER'),('"
              + org
              + "','"
              + admin
              + "','ADMIN')");
    }
  }

  String path(String org) {
    return "/api/v1/organizations/" + org;
  }

  @Test
  void creationAndDiscoveryAreAtomicAndTenantScoped() throws Exception {
    String one = create("First"), two = create("Second");
    var list = o.json("GET", "/api/v1/me/organizations", null);
    assertThat(list.statusCode()).isEqualTo(200);
    assertThat(list.body()).contains(one, two, "OWNER");
    assertThat(x.json("GET", "/api/v1/me/organizations", null).body()).doesNotContain(one, two);
    assertThat(x.json("GET", path(one), null).statusCode()).isEqualTo(404);
    assertThat(o.json("GET", path(one), null).body())
        .contains("First", "OWNER")
        .doesNotContain("password_hash");
  }

  @Test
  void realHibernateUpdateHonorsColumnGrantsAndVersion() throws Exception {
    String org = create("Original");
    var updated = o.json("PATCH", path(org), Map.of("name", "Updated", "expectedVersion", 0));
    assertThat(updated.statusCode()).isEqualTo(200);
    assertThat(ApiBrowser.JSON.readTree(updated.body()).path("version").asLong()).isEqualTo(1);
    assertThat(
            o.json("PATCH", path(org), Map.of("name", "Stale", "expectedVersion", 0)).statusCode())
        .isEqualTo(409);
    assertThat(o.json("PATCH", path(org), Map.of("name", "")).statusCode()).isEqualTo(400);
    assertThat(o.json("GET", path(org) + "/audit-events", null).body())
        .contains("ORGANIZATION_CREATED", "ORGANIZATION_RENAMED");
  }

  @Test
  void memberMayReadOrganizationButCannotAdministerOrReadGlobalDirectory() throws Exception {
    String org = create("Permission test");
    memberships(org);
    assertThat(m.json("GET", path(org), null).statusCode()).isEqualTo(200);
    assertThat(
            m.json("PATCH", path(org), Map.of("name", "Forbidden", "expectedVersion", 0))
                .statusCode())
        .isEqualTo(403);
    assertThat(m.json("GET", path(org) + "/members", null).statusCode()).isEqualTo(403);
    assertThat(m.json("GET", path(org) + "/audit-events", null).statusCode()).isEqualTo(403);
    assertThat(a.json("GET", path(org) + "/members", null).body())
        .contains(member.toString(), owner.toString(), "OWNER");
  }

  @Test
  void ownerTransferRoleLimitsRemovalAndLeavePreserveOwnership() throws Exception {
    String org = create("Ownership");
    memberships(org);
    assertThat(
            a.json("PATCH", path(org) + "/members/" + admin, Map.of("role", "MEMBER")).statusCode())
        .isEqualTo(403);
    assertThat(
            a.json("PATCH", path(org) + "/members/" + member, Map.of("role", "ADMIN")).statusCode())
        .isEqualTo(403);
    assertThat(o.json("POST", path(org) + "/leave", null).statusCode()).isEqualTo(409);
    assertThat(o.json("DELETE", path(org) + "/members/" + owner, null).statusCode()).isEqualTo(409);
    assertThat(
            o.json(
                    "POST",
                    path(org) + "/ownership-transfer",
                    Map.of("userId", member, "expectedVersion", 0))
                .statusCode())
        .isEqualTo(200);
    assertThat(m.json("GET", path(org), null).body()).contains("OWNER");
    assertThat(
            o.json(
                    "POST",
                    path(org) + "/ownership-transfer",
                    Map.of("userId", admin, "expectedVersion", 1))
                .statusCode())
        .isEqualTo(403);
    assertThat(
            m.json("PATCH", path(org) + "/members/" + admin, Map.of("role", "MEMBER")).statusCode())
        .isEqualTo(204);
    assertThat(o.json("DELETE", path(org) + "/members/" + admin, null).statusCode()).isEqualTo(204);
    assertThat(a.json("GET", path(org), null).statusCode()).isEqualTo(404);
    assertThat(o.json("POST", path(org) + "/leave", null).statusCode()).isEqualTo(204);
    assertThat(o.json("GET", path(org), null).statusCode()).isEqualTo(404);
    assertThat(m.json("POST", path(org) + "/leave", null).statusCode()).isEqualTo(409);
  }
}
