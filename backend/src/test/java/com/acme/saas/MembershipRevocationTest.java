package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.organizations.OrganizationService;
import com.acme.saas.projects.ProjectService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MembershipRevocationTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
    r.add("spring.datasource.hikari.maximum-pool-size", () -> 4);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired OrganizationService organizations;
  @Autowired ProjectService projects;
  WorkFixture f;
  ApiBrowser owner, member;

  @BeforeEach
  void setup() throws Exception {
    f = WorkFixture.create(jdbc, encoder, organizations);
    owner = f.browser(port, f.owner());
    member = f.browser(port, f.member());
  }

  UUID project(String name) throws Exception {
    UUID project = projects.create(f.owner(), f.org(), name, "").id();
    projects.add(f.owner(), f.org(), project, f.member());
    return project;
  }

  String root(UUID project) {
    return f.root() + "/projects/" + project;
  }

  String task(UUID project, UUID assignee) throws Exception {
    var r =
        owner.json(
            "POST",
            root(project) + "/tasks",
            Map.of("title", "Assigned work", "assigneeUserId", assignee));
    assertThat(r.statusCode()).isEqualTo(201);
    return ApiBrowser.JSON.readTree(r.body()).path("id").asText();
  }

  String invite() throws Exception {
    var r =
        owner.json(
            "POST",
            f.root() + "/invitations",
            Map.of("email", f.member() + "@example.test", "role", "ADMIN"));
    assertThat(r.statusCode()).isEqualTo(201);
    return ApiBrowser.JSON.readTree(r.body()).path("id").asText();
  }

  void cleared(UUID project, String task, long version, boolean archived) throws Exception {
    var r = owner.json("GET", root(project) + "/tasks/" + task, null);
    assertThat(r.statusCode()).isEqualTo(200);
    var value = ApiBrowser.JSON.readTree(r.body());
    assertThat(value.path("assigneeUserId").isNull()).isTrue();
    assertThat(value.path("version").asLong()).isEqualTo(version);
    assertThat(value.path("archived").asBoolean()).isEqualTo(archived);
  }

  @Test
  void outstandingInvitationCannotRecreateRemovedMembership() throws Exception {
    String invitation = invite(), raw = InvitationFlowTest.token(invitation);
    assertThat(owner.json("DELETE", f.root() + "/members/" + f.member(), null).statusCode())
        .isEqualTo(204);
    assertThat(member.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode())
        .isEqualTo(400);
    assertThat(member.json("GET", f.root(), null).statusCode()).isEqualTo(404);
    try (var c = OrganizationSqlTest.admin()) {
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from delivery.email_outbox where reference_id='"
                      + invitation
                      + "' and state='CANCELLED' and payload is null"))
          .isEqualTo(1);
    }
  }

  @Test
  void collaboratorRemovalCleansActiveAndArchivedAssignmentsWithoutRemovingMembership()
      throws Exception {
    UUID project = project("Collaborator revocation");
    String active = task(project, f.member()),
        archived = task(project, f.member()),
        kept = task(project, f.owner());
    assertThat(
            owner
                .json(
                    "POST",
                    root(project) + "/tasks/" + archived + "/archive",
                    Map.of("expectedVersion", 0))
                .statusCode())
        .isEqualTo(200);
    projects.archive(f.owner(), f.org(), project, 0, true);
    assertThat(
            owner.json("DELETE", root(project) + "/collaborators/" + f.member(), null).statusCode())
        .isEqualTo(204);
    cleared(project, active, 1, false);
    cleared(project, archived, 2, true);
    var untouched =
        ApiBrowser.JSON.readTree(owner.json("GET", root(project) + "/tasks/" + kept, null).body());
    assertThat(untouched.path("assigneeUserId").asText()).isEqualTo(f.owner().toString());
    assertThat(untouched.path("version").asLong()).isZero();
    assertThat(member.json("GET", f.root(), null).statusCode()).isEqualTo(200);
    assertThat(member.json("GET", root(project), null).statusCode()).isEqualTo(404);
  }

  @Test
  void membershipRemovalCleansAllItsProjectsButPreservesOtherTenantAssignments() throws Exception {
    UUID one = project("Active project"), two = project("Archived project");
    String first = task(one, f.member()), second = task(two, f.member());
    owner.json("POST", root(two) + "/tasks/" + second + "/archive", Map.of("expectedVersion", 0));
    projects.archive(f.owner(), f.org(), two, 0, true);
    try (var c = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(
          c,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + f.foreignOrg()
              + "','"
              + f.member()
              + "','MEMBER')");
    }
    UUID foreignProject =
        projects.create(f.outsider(), f.foreignOrg(), "Keep other tenant", "").id();
    projects.add(f.outsider(), f.foreignOrg(), foreignProject, f.member());
    var outsider = f.browser(port, f.outsider());
    String foreignRoot =
        "/api/v1/organizations/" + f.foreignOrg() + "/projects/" + foreignProject + "/tasks";
    var created =
        outsider.json(
            "POST",
            foreignRoot,
            Map.of("title", "Foreign assignment", "assigneeUserId", f.member()));
    assertThat(created.statusCode()).isEqualTo(201);
    String foreignTask = ApiBrowser.JSON.readTree(created.body()).path("id").asText();
    assertThat(owner.json("DELETE", f.root() + "/members/" + f.member(), null).statusCode())
        .isEqualTo(204);
    cleared(one, first, 1, false);
    cleared(two, second, 2, true);
    var preserved =
        ApiBrowser.JSON.readTree(
            outsider.json("GET", foreignRoot + "/" + foreignTask, null).body());
    assertThat(preserved.path("assigneeUserId").asText()).isEqualTo(f.member().toString());
    assertThat(preserved.path("version").asLong()).isZero();
    assertThat(member.json("GET", foreignRoot + "/" + foreignTask, null).statusCode())
        .isEqualTo(200);
    assertThat(member.json("GET", f.root(), null).statusCode()).isEqualTo(404);
  }

  @Test
  void voluntaryDepartureCleansAssignmentsAndOldInvitations() throws Exception {
    UUID project = project("Departure");
    String assigned = task(project, f.member()),
        invitation = invite(),
        raw = InvitationFlowTest.token(invitation);
    assertThat(member.json("POST", f.root() + "/leave", null).statusCode()).isEqualTo(204);
    cleared(project, assigned, 1, false);
    assertThat(member.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode())
        .isEqualTo(400);
  }

  @Test
  void auditFailureRollsBackRevocationVersionsAndInvitationCancellation() throws Exception {
    UUID project = project("Atomic cleanup");
    String assigned = task(project, f.member()), invitation = invite();
    try (var c = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(c, "create sequence app.test_revocation_audit_hit");
      OrganizationSqlTest.sql(
          c, "grant usage on sequence app.test_revocation_audit_hit to app_web");
      OrganizationSqlTest.sql(
          c,
          "create function app.test_revocation_failure() returns trigger language plpgsql as $$ begin if NEW.organization_id='"
              + f.org()
              + "' and NEW.action='MEMBER_REMOVED' then perform nextval('app.test_revocation_audit_hit'); raise exception 'test rollback' using errcode='23514'; end if; return NEW; end $$");
      OrganizationSqlTest.sql(
          c,
          "create trigger test_revocation_failure before insert on app.audit_events for each row execute function app.test_revocation_failure()");
      try {
        assertThat(owner.json("DELETE", f.root() + "/members/" + f.member(), null).statusCode())
            .isEqualTo(409);
        assertThat(
                OrganizationSqlTest.count(
                    c, "select count(*) from app.test_revocation_audit_hit where is_called"))
            .isEqualTo(1);
        assertThat(member.json("GET", root(project), null).statusCode()).isEqualTo(200);
        var value =
            ApiBrowser.JSON.readTree(
                owner.json("GET", root(project) + "/tasks/" + assigned, null).body());
        assertThat(value.path("assigneeUserId").asText()).isEqualTo(f.member().toString());
        assertThat(value.path("version").asLong()).isZero();
        assertThat(
                OrganizationSqlTest.count(
                    c,
                    "select count(*) from app.invitations i join delivery.email_outbox e on e.reference_id=i.id where i.id='"
                        + invitation
                        + "' and i.state='PENDING' and e.state='PENDING' and e.payload is not null"))
            .isEqualTo(1);
      } finally {
        OrganizationSqlTest.sql(c, "drop trigger test_revocation_failure on app.audit_events");
        OrganizationSqlTest.sql(c, "drop function app.test_revocation_failure()");
        OrganizationSqlTest.sql(c, "drop sequence app.test_revocation_audit_hit");
      }
    }
  }

  @FunctionalInterface
  interface Call {
    int run() throws Exception;
  }

  List<Integer> queued(Call first, Call second) throws Exception {
    try (var block = OrganizationSqlTest.web();
        var adminDb = OrganizationSqlTest.admin();
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
      OrganizationSqlTest.context(block, f.owner(), f.org());
      OrganizationSqlTest.sql(
          block, "select id from app.organizations where id='" + f.org() + "' for update");
      var one = executor.submit(() -> first.run());
      SessionSecurityTest.awaitSql(
          adminDb,
          "select count(*)>=1 from pg_stat_activity where usename='app_web' and cardinality(pg_blocking_pids(pid))>0");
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

  @Test
  void invitationPrelookupCannotOutliveMembershipRevocation() throws Exception {
    String invitation = invite(), raw = InvitationFlowTest.token(invitation);
    assertThat(
            queued(
                () -> owner.json("DELETE", f.root() + "/members/" + f.member(), null).statusCode(),
                () ->
                    member
                        .json("POST", "/api/v1/invitations/accept", Map.of("token", raw))
                        .statusCode()))
        .containsExactly(204, 400);
    assertThat(member.json("GET", f.root(), null).statusCode()).isEqualTo(404);
  }

  @Test
  void acceptanceBeforeRemovalIsConsumedAndCannotRestoreAccessLater() throws Exception {
    String invitation = invite(), raw = InvitationFlowTest.token(invitation);
    assertThat(
            queued(
                () ->
                    member
                        .json("POST", "/api/v1/invitations/accept", Map.of("token", raw))
                        .statusCode(),
                () -> owner.json("DELETE", f.root() + "/members/" + f.member(), null).statusCode()))
        .containsExactly(200, 204);
    assertThat(member.json("GET", f.root(), null).statusCode()).isEqualTo(404);
    assertThat(member.json("POST", "/api/v1/invitations/accept", Map.of("token", raw)).statusCode())
        .isEqualTo(400);
  }
}
