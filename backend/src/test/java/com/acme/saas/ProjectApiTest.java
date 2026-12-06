package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.organizations.OrganizationService;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProjectApiTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired OrganizationService organizations;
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

  String root() {
    return f.root() + "/projects";
  }

  String create(String name) throws Exception {
    var r = owner.json("POST", root(), Map.of("name", name, "description", "Project details"));
    assertThat(r.statusCode()).isEqualTo(201);
    String id = ApiBrowser.JSON.readTree(r.body()).path("id").asText();
    assertThat(r.headers().firstValue("Location").orElse("")).endsWith("/" + id);
    assertThat(ApiBrowser.JSON.readTree(r.body()).path("createdAt").asText()).isNotBlank();
    return id;
  }

  void add(String project, UUID user) throws Exception {
    assertThat(
            owner.json("PUT", root() + "/" + project + "/collaborators/" + user, null).statusCode())
        .isEqualTo(204);
  }

  @Test
  void managementRolesAndForeignIdsAreEnforced() throws Exception {
    String id = create("Private work");
    assertThat(admin.json("POST", root(), Map.of("name", "Admin project")).statusCode())
        .isEqualTo(201);
    assertThat(member.json("POST", root(), Map.of("name", "Forbidden")).statusCode())
        .isEqualTo(403);
    assertThat(member.json("GET", root() + "/" + id, null).statusCode()).isEqualTo(404);
    assertThat(
            member
                .json("PATCH", root() + "/" + id, Map.of("name", "Forbidden", "expectedVersion", 0))
                .statusCode())
        .isEqualTo(404);
    assertThat(outsider.json("GET", root() + "/" + id, null).statusCode()).isEqualTo(404);
    assertThat(
            owner
                .json("GET", "/api/v1/organizations/" + f.foreignOrg() + "/projects/" + id, null)
                .statusCode())
        .isEqualTo(404);
  }

  @Test
  void memberListsAndCollaboratorsContainOnlyAccessibleProjectData() throws Exception {
    String visible = create("Visible work"), hidden = create("Hidden work");
    add(visible, f.member());
    var list = member.json("GET", root(), null);
    assertThat(list.statusCode()).isEqualTo(200);
    assertThat(list.body()).contains(visible, "Visible work").doesNotContain(hidden, "Hidden work");
    assertThat(member.json("GET", root() + "?q=Hidden", null).body()).doesNotContain(hidden);
    assertThat(member.json("GET", root() + "/" + visible, null).statusCode()).isEqualTo(200);
    assertThat(
            member
                .json(
                    "PATCH",
                    root() + "/" + visible,
                    Map.of("name", "Forbidden", "expectedVersion", 0))
                .statusCode())
        .isEqualTo(403);
    var collaborators = member.json("GET", root() + "/" + visible + "/collaborators", null);
    assertThat(collaborators.statusCode()).isEqualTo(200);
    assertThat(collaborators.body())
        .contains(f.owner().toString(), f.member().toString())
        .doesNotContain(f.admin().toString(), f.outsider().toString());
    assertThat(member.json("GET", root() + "/" + hidden + "/collaborators", null).statusCode())
        .isEqualTo(404);
  }

  @Test
  void genuineJpaUpdateUsesVersionAndImmutableScopeGrants() throws Exception {
    String id = create("Before");
    var update =
        owner.json(
            "PATCH",
            root() + "/" + id,
            Map.of("name", "After", "description", "New details", "expectedVersion", 0));
    assertThat(update.statusCode()).isEqualTo(200);
    assertThat(ApiBrowser.JSON.readTree(update.body()).path("version").asLong()).isEqualTo(1);
    assertThat(
            owner
                .json(
                    "PATCH", root() + "/" + id, Map.of("name", "Lost update", "expectedVersion", 0))
                .statusCode())
        .isEqualTo(409);
    assertThat(owner.json("GET", root() + "/" + id, null).body())
        .contains("After")
        .doesNotContain("Lost update");
    assertThat(
            owner.json("PATCH", root() + "/" + id, Map.of("name", "Missing version")).statusCode())
        .isEqualTo(400);
    assertThat(owner.json("POST", root(), Map.of("name", " ")).statusCode()).isEqualTo(400);
    assertThat(
            owner
                .json(
                    "PATCH",
                    root() + "/" + id,
                    Map.of("description", "x".repeat(10001), "expectedVersion", 1))
                .statusCode())
        .isEqualTo(400);
  }

  @Test
  void archivedProjectsStayReadableButOnlyRestoreAndSecurityRemovalMutateThem() throws Exception {
    String id = create("Archive me");
    add(id, f.member());
    var archived = owner.json("POST", root() + "/" + id + "/archive", Map.of("expectedVersion", 0));
    assertThat(archived.statusCode()).isEqualTo(200);
    assertThat(ApiBrowser.JSON.readTree(archived.body()).path("archived").asBoolean()).isTrue();
    assertThat(member.json("GET", root() + "/" + id, null).statusCode()).isEqualTo(200);
    assertThat(owner.json("GET", root(), null).body()).doesNotContain(id);
    assertThat(owner.json("GET", root() + "?includeArchived=true", null).body()).contains(id);
    assertThat(
            owner
                .json(
                    "PATCH", root() + "/" + id, Map.of("name", "Cannot edit", "expectedVersion", 1))
                .statusCode())
        .isEqualTo(409);
    assertThat(
            owner.json("PUT", root() + "/" + id + "/collaborators/" + f.admin(), null).statusCode())
        .isEqualTo(409);
    assertThat(
            owner
                .json("DELETE", root() + "/" + id + "/collaborators/" + f.member(), null)
                .statusCode())
        .isEqualTo(204);
    var restored = owner.json("POST", root() + "/" + id + "/restore", Map.of("expectedVersion", 1));
    assertThat(restored.statusCode()).isEqualTo(200);
    assertThat(ApiBrowser.JSON.readTree(restored.body()).path("version").asLong()).isEqualTo(2);
  }

  @Test
  void collaboratorsRequireOrganizationMembershipAndAdminPermission() throws Exception {
    String id = create("Team");
    add(id, f.member());
    add(id, f.member());
    assertThat(
            member
                .json("PUT", root() + "/" + id + "/collaborators/" + f.admin(), null)
                .statusCode())
        .isEqualTo(403);
    assertThat(
            owner
                .json("PUT", root() + "/" + id + "/collaborators/" + f.outsider(), null)
                .statusCode())
        .isEqualTo(404);
    assertThat(
            admin
                .json("DELETE", root() + "/" + id + "/collaborators/" + f.member(), null)
                .statusCode())
        .isEqualTo(204);
    assertThat(member.json("GET", root() + "/" + id, null).statusCode()).isEqualTo(404);
  }

  @Test
  void paginationSearchAndSortAreBoundedAndLiteral() throws Exception {
    String percent = create("100% ready"), similar = create("100X ready");
    create("Alpha");
    create("Beta");
    var search = owner.json("GET", root() + "?q=%25", null);
    assertThat(search.body()).contains(percent).doesNotContain(similar);
    var first =
        ApiBrowser.JSON.readTree(owner.json("GET", root() + "?size=1&sort=name", null).body());
    var second =
        ApiBrowser.JSON.readTree(
            owner.json("GET", root() + "?page=1&size=1&sort=name", null).body());
    assertThat(first.path("items").size()).isEqualTo(1);
    assertThat(first.path("hasNext").asBoolean()).isTrue();
    assertThat(first.path("items").get(0).path("id").asText())
        .isNotEqualTo(second.path("items").get(0).path("id").asText());
    for (String query :
        List.of("size=101", "size=0", "page=-1", "sort=invalid", "direction=sideways"))
      assertThat(owner.json("GET", root() + "?" + query, null).statusCode()).isEqualTo(400);
  }
}
