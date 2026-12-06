package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.organizations.OrganizationService;
import com.acme.saas.projects.ProjectService;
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
class TaskConcurrencyTest {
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
  UUID project;
  String task;
  ApiBrowser owner, member;

  @BeforeEach
  void setup() throws Exception {
    f = WorkFixture.create(jdbc, encoder, organizations);
    project = projects.create(f.owner(), f.org(), "Concurrent project", "").id();
    projects.add(f.owner(), f.org(), project, f.member());
    owner = f.browser(port, f.owner());
    member = f.browser(port, f.member());
    var r = owner.json("POST", root(), Map.of("title", "Original", "assigneeUserId", f.member()));
    assertThat(r.statusCode()).isEqualTo(201);
    task = ApiBrowser.JSON.readTree(r.body()).path("id").asText();
  }

  String projectRoot() {
    return f.root() + "/projects/" + project;
  }

  String root() {
    return projectRoot() + "/tasks";
  }

  @FunctionalInterface
  interface Call {
    int run() throws Exception;
  }

  List<Integer> editFirst(Call second) throws Exception {
    try (var admin = OrganizationSqlTest.admin();
        var executor = Executors.newFixedThreadPool(2)) {
      OrganizationSqlTest.sql(admin, "select pg_advisory_lock(9413301)");
      OrganizationSqlTest.sql(
          admin,
          "create function app.test_task_barrier() returns trigger language plpgsql as $$ begin if NEW.id='"
              + task
              + "' then perform pg_advisory_xact_lock(9413301); end if; return NEW; end $$");
      OrganizationSqlTest.sql(
          admin,
          "create trigger test_task_barrier before update on app.tasks for each row execute function app.test_task_barrier()");
      try {
        var one =
            executor.submit(
                () ->
                    member
                        .json(
                            "PATCH",
                            root() + "/" + task,
                            Map.of("title", "First edit", "expectedVersion", 0))
                        .statusCode());
        SessionSecurityTest.awaitSql(
            admin,
            "select exists(select 1 from pg_stat_activity where usename='app_web' and wait_event='advisory')");
        var two = executor.submit(() -> second.run());
        try {
          SessionSecurityTest.awaitSql(
              admin,
              "select count(*)>=2 from pg_stat_activity where usename='app_web' and cardinality(pg_blocking_pids(pid))>0");
        } finally {
          OrganizationSqlTest.sql(admin, "select pg_advisory_unlock(9413301)");
        }
        return List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS));
      } finally {
        OrganizationSqlTest.sql(admin, "select pg_advisory_unlock(9413301)");
        OrganizationSqlTest.sql(admin, "drop trigger test_task_barrier on app.tasks");
        OrganizationSqlTest.sql(admin, "drop function app.test_task_barrier()");
      }
    }
  }

  List<Integer> queued(Call first, Call second) throws Exception {
    try (var block = OrganizationSqlTest.web();
        var admin = OrganizationSqlTest.admin();
        var executor = Executors.newFixedThreadPool(2)) {
      OrganizationSqlTest.context(block, f.owner(), f.org());
      OrganizationSqlTest.sql(
          block, "select id from app.organizations where id='" + f.org() + "' for update");
      var one = executor.submit(() -> first.run());
      SessionSecurityTest.awaitSql(
          admin,
          "select count(*)>=1 from pg_stat_activity where usename='app_web' and cardinality(pg_blocking_pids(pid))>0");
      var two = executor.submit(() -> second.run());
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

  @Test
  void twoActualJpaEditsOfSameVersionHaveOneWinner() throws Exception {
    assertThat(
            editFirst(
                () ->
                    owner
                        .json(
                            "PATCH",
                            root() + "/" + task,
                            Map.of("title", "Second edit", "expectedVersion", 0))
                        .statusCode()))
        .containsExactly(200, 409);
    var value = ApiBrowser.JSON.readTree(owner.json("GET", root() + "/" + task, null).body());
    assertThat(value.path("title").asText()).isEqualTo("First edit");
    assertThat(value.path("version").asLong()).isEqualTo(1);
  }

  @Test
  void inFlightAuthorizedEditCompletesBeforeCollaboratorRevocationAndCleanup() throws Exception {
    assertThat(
            editFirst(
                () ->
                    owner
                        .json("DELETE", projectRoot() + "/collaborators/" + f.member(), null)
                        .statusCode()))
        .containsExactly(200, 204);
    var value = ApiBrowser.JSON.readTree(owner.json("GET", root() + "/" + task, null).body());
    assertThat(value.path("title").asText()).isEqualTo("First edit");
    assertThat(value.path("version").asLong()).isEqualTo(2);
    assertThat(value.path("assigneeUserId").isNull()).isTrue();
    assertThat(member.json("GET", root() + "/" + task, null).statusCode()).isEqualTo(404);
  }

  @Test
  void collaboratorRevocationBeforeWaitingEditRechecksVisibility() throws Exception {
    assertThat(
            queued(
                () ->
                    owner
                        .json("DELETE", projectRoot() + "/collaborators/" + f.member(), null)
                        .statusCode(),
                () ->
                    member
                        .json(
                            "PATCH",
                            root() + "/" + task,
                            Map.of("title", "Too late", "expectedVersion", 0))
                        .statusCode()))
        .containsExactly(204, 404);
    var value = ApiBrowser.JSON.readTree(owner.json("GET", root() + "/" + task, null).body());
    assertThat(value.path("title").asText()).isEqualTo("Original");
    assertThat(value.path("version").asLong()).isEqualTo(1);
    assertThat(value.path("assigneeUserId").isNull()).isTrue();
  }

  @Test
  void membershipRevocationBeforeWaitingEditRechecksMembership() throws Exception {
    assertThat(
            queued(
                () -> owner.json("DELETE", f.root() + "/members/" + f.member(), null).statusCode(),
                () ->
                    member
                        .json(
                            "PATCH",
                            root() + "/" + task,
                            Map.of("title", "Too late", "expectedVersion", 0))
                        .statusCode()))
        .containsExactly(204, 404);
    assertThat(member.json("GET", f.root(), null).statusCode()).isEqualTo(404);
  }

  @Test
  void projectArchiveWaitsForAuthorizedEditAndBlocksSubsequentMutation() throws Exception {
    assertThat(
            editFirst(
                () ->
                    owner
                        .json("POST", projectRoot() + "/archive", Map.of("expectedVersion", 0))
                        .statusCode()))
        .containsExactly(200, 200);
    assertThat(
            member
                .json(
                    "PATCH",
                    root() + "/" + task,
                    Map.of("title", "After archive", "expectedVersion", 1))
                .statusCode())
        .isEqualTo(409);
    var value = ApiBrowser.JSON.readTree(owner.json("GET", root() + "/" + task, null).body());
    assertThat(value.path("title").asText()).isEqualTo("First edit");
    assertThat(value.path("version").asLong()).isEqualTo(1);
  }

  @Test
  void archiveBeforeWaitingEditBlocksItWithoutChangingTaskVersion() throws Exception {
    assertThat(
            queued(
                () ->
                    owner
                        .json("POST", projectRoot() + "/archive", Map.of("expectedVersion", 0))
                        .statusCode(),
                () ->
                    member
                        .json(
                            "PATCH",
                            root() + "/" + task,
                            Map.of("title", "Too late", "expectedVersion", 0))
                        .statusCode()))
        .containsExactly(200, 409);
    var value = ApiBrowser.JSON.readTree(owner.json("GET", root() + "/" + task, null).body());
    assertThat(value.path("title").asText()).isEqualTo("Original");
    assertThat(value.path("version").asLong()).isZero();
  }
}
