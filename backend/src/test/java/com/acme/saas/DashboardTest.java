package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.organizations.OrganizationService;
import com.acme.saas.projects.ProjectService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DashboardTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @TestConfiguration
  static class Dates {
    @Bean
    @Primary
    Clock dashboardClock() {
      return Clock.fixed(Instant.parse("2035-06-10T23:30:00Z"), ZoneId.of("Pacific/Kiritimati"));
    }
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired OrganizationService organizations;
  @Autowired ProjectService projects;
  WorkFixture f;
  ApiBrowser owner, admin, member, outsider;

  @BeforeEach
  void setup() throws Exception {
    f = WorkFixture.create(jdbc, encoder, organizations);
    owner = f.browser(port, f.owner());
    admin = f.browser(port, f.admin());
    member = f.browser(port, f.member());
    outsider = f.browser(port, f.outsider());
  }

  UUID project(UUID actor, UUID org, String name) {
    return projects.create(actor, org, name, "").id();
  }

  String task(ApiBrowser browser, UUID org, UUID project, String status, UUID assignee, String due)
      throws Exception {
    var body = new LinkedHashMap<String, Object>();
    body.put("title", "Metric fixture");
    body.put("status", status);
    if (assignee != null) body.put("assigneeUserId", assignee);
    if (due != null) body.put("dueDate", due);
    var r =
        browser.json(
            "POST", "/api/v1/organizations/" + org + "/projects/" + project + "/tasks", body);
    assertThat(r.statusCode()).isEqualTo(201);
    return ApiBrowser.JSON.readTree(r.body()).path("id").asText();
  }

  void metrics(
      ApiBrowser browser,
      long projects,
      long todo,
      long progress,
      long done,
      long mine,
      long overdue)
      throws Exception {
    var r = browser.json("GET", f.root() + "/dashboard", null);
    assertThat(r.statusCode()).isEqualTo(200);
    var value = ApiBrowser.JSON.readTree(r.body());
    String[] keys = {"activeProjects", "todo", "inProgress", "done", "assignedToMe", "overdue"};
    long[] expected = {projects, todo, progress, done, mine, overdue};
    for (int i = 0; i < keys.length; i++) {
      assertThat(value.hasNonNull(keys[i])).isTrue();
      assertThat(value.path(keys[i]).asLong()).as(keys[i]).isEqualTo(expected[i]);
    }
  }

  @Test
  void aggregatesExcludePrivateProjectsArchivesAndOtherTenantsAndUseUtcDate() throws Exception {
    UUID visible = project(f.owner(), f.org(), "Visible"),
        hidden = project(f.owner(), f.org(), "Hidden"),
        archived = project(f.owner(), f.org(), "Archived"),
        foreign = project(f.outsider(), f.foreignOrg(), "Foreign");
    projects.add(f.owner(), f.org(), visible, f.member());
    task(owner, f.org(), visible, "TODO", f.member(), "2035-06-09");
    task(owner, f.org(), visible, "IN_PROGRESS", f.owner(), "2035-06-10");
    task(owner, f.org(), visible, "DONE", f.member(), "2035-06-01");
    task(owner, f.org(), visible, "TODO", null, null);
    String archivedTask = task(owner, f.org(), visible, "TODO", f.member(), "2035-06-01");
    assertThat(
            owner
                .json(
                    "POST",
                    f.root() + "/projects/" + visible + "/tasks/" + archivedTask + "/archive",
                    Map.of("expectedVersion", 0))
                .statusCode())
        .isEqualTo(200);
    task(owner, f.org(), hidden, "TODO", f.owner(), "2035-06-09");
    task(owner, f.org(), archived, "TODO", f.owner(), "2035-06-09");
    projects.archive(f.owner(), f.org(), archived, 0, true);
    task(outsider, f.foreignOrg(), foreign, "TODO", f.outsider(), "2035-06-09");
    metrics(member, 1, 2, 1, 1, 2, 1);
    metrics(owner, 2, 3, 1, 1, 2, 2);
    metrics(admin, 2, 3, 1, 1, 0, 2);
    assertThat(outsider.json("GET", f.root() + "/dashboard", null).statusCode()).isEqualTo(404);
  }

  @Test
  void emptyAndRevokedProjectVisibilityProduceZeroCounts() throws Exception {
    metrics(member, 0, 0, 0, 0, 0, 0);
    UUID visible = project(f.owner(), f.org(), "Visible");
    projects.add(f.owner(), f.org(), visible, f.member());
    task(owner, f.org(), visible, "TODO", f.member(), "2035-06-09");
    metrics(member, 1, 1, 0, 0, 1, 1);
    projects.remove(f.owner(), f.org(), visible, f.member());
    metrics(member, 0, 0, 0, 0, 0, 0);
  }
}
