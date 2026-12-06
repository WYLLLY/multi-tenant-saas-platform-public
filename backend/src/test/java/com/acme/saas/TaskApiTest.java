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
class TaskApiTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired OrganizationService organizations;
  @Autowired ProjectService projects;
  WorkFixture f;
  ApiBrowser owner, admin, member, outsider;
  UUID project, hidden, foreign;

  @BeforeEach
  void setup() throws Exception {
    f = WorkFixture.create(jdbc, encoder, organizations);
    project = projects.create(f.owner(), f.org(), "Visible work", "").id();
    hidden = projects.create(f.owner(), f.org(), "Hidden work", "").id();
    foreign = projects.create(f.outsider(), f.foreignOrg(), "Foreign work", "").id();
    projects.add(f.owner(), f.org(), project, f.member());
    owner = f.browser(port, f.owner());
    admin = f.browser(port, f.admin());
    member = f.browser(port, f.member());
    outsider = f.browser(port, f.outsider());
  }

  String root() {
    return f.root() + "/projects/" + project + "/tasks";
  }

  String task(String title, Map<String, Object> extras) throws Exception {
    var body = new LinkedHashMap<String, Object>();
    body.put("title", title);
    body.put("description", "Task details");
    body.putAll(extras);
    var r = owner.json("POST", root(), body);
    assertThat(r.statusCode()).isEqualTo(201);
    String id = ApiBrowser.JSON.readTree(r.body()).path("id").asText();
    assertThat(r.headers().firstValue("Location").orElse("")).endsWith("/" + id);
    return id;
  }

  @Test
  void tasksRequireVisibleProjectAndCorrectParent() throws Exception {
    var created = member.json("POST", root(), Map.of("title", "Member work"));
    assertThat(created.statusCode()).isEqualTo(201);
    String id = ApiBrowser.JSON.readTree(created.body()).path("id").asText();
    assertThat(admin.json("GET", root() + "/" + id, null).statusCode()).isEqualTo(200);
    assertThat(
            member
                .json(
                    "POST", f.root() + "/projects/" + hidden + "/tasks", Map.of("title", "Private"))
                .statusCode())
        .isEqualTo(404);
    assertThat(member.json("GET", f.root() + "/projects/" + hidden + "/tasks", null).statusCode())
        .isEqualTo(404);
    assertThat(
            owner.json("GET", f.root() + "/projects/" + hidden + "/tasks/" + id, null).statusCode())
        .isEqualTo(404);
    assertThat(outsider.json("GET", root() + "/" + id, null).statusCode()).isEqualTo(404);
    assertThat(
            owner
                .json(
                    "GET",
                    "/api/v1/organizations/"
                        + f.foreignOrg()
                        + "/projects/"
                        + foreign
                        + "/tasks/"
                        + id,
                    null)
                .statusCode())
        .isEqualTo(404);
  }

  @Test
  void partialEditsDistinguishOmissionFromExplicitNull() throws Exception {
    String id = task("Initial", Map.of("dueDate", "2026-11-15", "assigneeUserId", f.member()));
    var first =
        member.json(
            "PATCH",
            root() + "/" + id,
            Map.of("title", "Changed", "status", "DONE", "expectedVersion", 0));
    assertThat(first.statusCode()).isEqualTo(200);
    var value = ApiBrowser.JSON.readTree(first.body());
    assertThat(value.path("version").asLong()).isEqualTo(1);
    assertThat(value.path("assigneeUserId").asText()).isEqualTo(f.member().toString());
    assertThat(value.path("dueDate").asText()).isEqualTo("2026-11-15");
    var clear = new LinkedHashMap<String, Object>();
    clear.put("expectedVersion", 1);
    clear.put("dueDate", null);
    clear.put("assigneeUserId", null);
    clear.put("status", "IN_PROGRESS");
    var second = member.json("PATCH", root() + "/" + id, clear);
    assertThat(second.statusCode()).isEqualTo(200);
    value = ApiBrowser.JSON.readTree(second.body());
    assertThat(value.path("dueDate").isNull()).isTrue();
    assertThat(value.path("assigneeUserId").isNull()).isTrue();
    assertThat(value.path("title").asText()).isEqualTo("Changed");
    assertThat(value.path("version").asLong()).isEqualTo(2);
  }

  @Test
  void evenAdministratorsMustBeCollaboratorsToReceiveAssignments() throws Exception {
    String id = task("Assignment", Map.of("assigneeUserId", f.owner()));
    projects.add(f.owner(), f.org(), hidden, f.admin());
    for (UUID target : List.of(f.admin(), f.outsider(), UUID.randomUUID()))
      assertThat(
              owner
                  .json(
                      "PATCH",
                      root() + "/" + id,
                      Map.of("assigneeUserId", target, "expectedVersion", 0))
                  .statusCode())
          .isEqualTo(400);
    projects.add(f.owner(), f.org(), project, f.admin());
    assertThat(
            admin
                .json(
                    "PATCH",
                    root() + "/" + id,
                    Map.of("assigneeUserId", f.admin(), "expectedVersion", 0))
                .statusCode())
        .isEqualTo(200);
  }

  @Test
  void versionsRejectStaleOrMalformedChangesWithoutOverwriting() throws Exception {
    String id = task("Original", Map.of());
    assertThat(
            owner
                .json("PATCH", root() + "/" + id, Map.of("title", "Winner", "expectedVersion", 0))
                .statusCode())
        .isEqualTo(200);
    assertThat(
            member
                .json(
                    "PATCH",
                    root() + "/" + id,
                    Map.of("title", "Lost update", "expectedVersion", 0))
                .statusCode())
        .isEqualTo(409);
    assertThat(owner.json("GET", root() + "/" + id, null).body())
        .contains("Winner")
        .doesNotContain("Lost update");
    for (Object version : List.of(-1, 0.5, "1"))
      assertThat(
              owner
                  .json(
                      "PATCH",
                      root() + "/" + id,
                      Map.of("title", "Invalid version", "expectedVersion", version))
                  .statusCode())
          .isEqualTo(400);
    assertThat(
            owner.json("PATCH", root() + "/" + id, Map.of("title", "Missing version")).statusCode())
        .isEqualTo(400);
    assertThat(owner.json("PATCH", root() + "/" + id, Map.of("expectedVersion", 1)).statusCode())
        .isEqualTo(400);
  }

  @Test
  void validationRejectsInvalidEnumsTextDatesNullsAndScopeFields() throws Exception {
    String id = task("Validation", Map.of());
    for (Map<String, Object> changes :
        List.of(
            Map.<String, Object>of("status", "BROKEN"),
            Map.<String, Object>of("priority", "URGENT"),
            Map.<String, Object>of("dueDate", "tomorrow"),
            Map.<String, Object>of("title", " "),
            Map.<String, Object>of("description", "x".repeat(10001)),
            Map.<String, Object>of("organizationId", f.foreignOrg(), "title", "Moved"))) {
      var body = new LinkedHashMap<String, Object>(changes);
      body.put("expectedVersion", 0);
      assertThat(owner.json("PATCH", root() + "/" + id, body).statusCode()).isEqualTo(400);
    }
    for (String field : List.of("title", "description", "status", "priority")) {
      var body = new LinkedHashMap<String, Object>();
      body.put("expectedVersion", 0);
      body.put(field, null);
      assertThat(owner.json("PATCH", root() + "/" + id, body).statusCode()).isEqualTo(400);
    }
  }

  @Test
  void taskAndProjectArchivesHaveIndependentLifecycles() throws Exception {
    String id = task("Keep archived", Map.of());
    var archived =
        member.json("POST", root() + "/" + id + "/archive", Map.of("expectedVersion", 0));
    assertThat(archived.statusCode()).isEqualTo(200);
    assertThat(owner.json("GET", root(), null).body()).doesNotContain(id);
    assertThat(member.json("GET", root() + "?includeArchived=true", null).body()).contains(id);
    assertThat(member.json("GET", root() + "/" + id, null).statusCode()).isEqualTo(200);
    assertThat(
            member
                .json("PATCH", root() + "/" + id, Map.of("title", "Closed", "expectedVersion", 1))
                .statusCode())
        .isEqualTo(409);
    projects.archive(f.owner(), f.org(), project, 0, true);
    assertThat(member.json("POST", root(), Map.of("title", "Closed project")).statusCode())
        .isEqualTo(409);
    assertThat(
            member
                .json("POST", root() + "/" + id + "/restore", Map.of("expectedVersion", 1))
                .statusCode())
        .isEqualTo(409);
    projects.archive(f.owner(), f.org(), project, 1, false);
    var current = ApiBrowser.JSON.readTree(owner.json("GET", root() + "/" + id, null).body());
    assertThat(current.path("archived").asBoolean()).isTrue();
    assertThat(current.path("version").asLong()).isEqualTo(1);
    assertThat(
            member
                .json("POST", root() + "/" + id + "/restore", Map.of("expectedVersion", 1))
                .statusCode())
        .isEqualTo(200);
  }

  @Test
  void filtersPaginationAndLiteralSearchRemainWithinTheVisibleParent() throws Exception {
    String
        selected =
            task(
                "100% work",
                Map.of("assigneeUserId", f.member(), "priority", "HIGH", "dueDate", "2026-11-01")),
        other = task("100X work", Map.of()),
        done = task("Completed", Map.of("status", "DONE"));
    var hiddenResponse =
        owner.json(
            "POST",
            f.root() + "/projects/" + hidden + "/tasks",
            Map.of("title", "Hidden % secret"));
    assertThat(hiddenResponse.statusCode()).isEqualTo(201);
    String hiddenTask = ApiBrowser.JSON.readTree(hiddenResponse.body()).path("id").asText();
    var search = member.json("GET", root() + "?q=%25", null);
    assertThat(search.body()).contains(selected).doesNotContain(other, hiddenTask);
    var filtered =
        member.json(
            "GET",
            root() + "?status=TODO&priority=HIGH&assignedToMe=true&dueBefore=2026-11-02",
            null);
    assertThat(filtered.body()).contains(selected).doesNotContain(other, done, hiddenTask);
    var page =
        ApiBrowser.JSON.readTree(member.json("GET", root() + "?size=1&sort=title", null).body());
    assertThat(page.path("items").size()).isEqualTo(1);
    assertThat(page.path("hasNext").asBoolean()).isTrue();
    for (String query :
        List.of(
            "size=101", "page=-1", "sort=invalid", "status=BAD", "priority=BAD", "dueBefore=bad"))
      assertThat(member.json("GET", root() + "?" + query, null).statusCode()).isEqualTo(400);
  }

  @Test
  void taskMutationsAuditSelectedFactsWithoutBodies() throws Exception {
    String id = task("Sensitive task content", Map.of());
    member.json(
        "PATCH", root() + "/" + id, Map.of("title", "Changed content", "expectedVersion", 0));
    member.json("POST", root() + "/" + id + "/archive", Map.of("expectedVersion", 1));
    member.json("POST", root() + "/" + id + "/restore", Map.of("expectedVersion", 2));
    var events = owner.json("GET", f.root() + "/audit-events?size=100", null);
    assertThat(events.statusCode()).isEqualTo(200);
    assertThat(events.body())
        .contains("TASK_CREATED", "TASK_UPDATED", "TASK_ARCHIVED", "TASK_RESTORED", id)
        .doesNotContain("Sensitive task content", "Changed content");
  }

  @Test
  void numericEnumValuesAreNotAcceptedAsOrdinals() throws Exception {
    String id = task("No ordinal values", Map.of());
    assertThat(
            owner
                .json("PATCH", root() + "/" + id, Map.of("status", 0, "expectedVersion", 0))
                .statusCode())
        .isEqualTo(400);
    assertThat(
            owner
                .json("PATCH", root() + "/" + id, Map.of("priority", 1, "expectedVersion", 0))
                .statusCode())
        .isEqualTo(400);
  }

  @Test
  void privatePatchTrackingFlagsCannotBeSubmitted() throws Exception {
    String id = task("No private flags", Map.of());
    assertThat(
            owner
                .json(
                    "PATCH",
                    root() + "/" + id,
                    Map.of("title", "Moved", "dueDatePresent", true, "expectedVersion", 0))
                .statusCode())
        .isEqualTo(400);
    assertThat(
            owner
                .json(
                    "PATCH",
                    root() + "/" + id,
                    Map.of("assigneePresent", true, "expectedVersion", 0))
                .statusCode())
        .isEqualTo(400);
  }
}
