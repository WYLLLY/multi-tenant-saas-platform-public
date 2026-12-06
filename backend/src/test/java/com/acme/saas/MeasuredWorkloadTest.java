package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;

import com.acme.saas.organizations.OrganizationService;
import com.acme.saas.projects.ProjectService;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import tools.jackson.databind.json.JsonMapper;

/** Bounded reproducible local measurements; no synthetic claim of production capacity. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MeasuredWorkloadTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry p) {
    PostgresFixture.configure(p);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired OrganizationService organizations;
  @Autowired ProjectService projects;

  @Test
  void measuresTenOrganizationsHundredProjectsAndTenThousandTasks() throws Exception {
    UUID owner = UUID.randomUUID(), member = UUID.randomUUID();
    for (UUID id : List.of(owner, member))
      jdbc.update(
          "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
          id,
          id + "@example.test",
          "Measured fixture",
          encoder.encode("Measured-Portfolio-2026!"));
    List<UUID> orgs = new ArrayList<>(), projectIds = new ArrayList<>();
    try (var c = OrganizationSqlTest.admin()) {
      for (int o = 0; o < 10; o++) {
        UUID org = organizations.create(owner, "Measured organization " + o).id();
        orgs.add(org);
        try (var s =
            c.prepareStatement(
                "insert into app.memberships(organization_id,user_id,base_role) values (?,?,'MEMBER')")) {
          s.setObject(1, org);
          s.setObject(2, member);
          s.executeUpdate();
        }
        for (int p = 0; p < 10; p++) {
          UUID project = projects.create(owner, org, "Measured project " + p, "").id();
          projectIds.add(project);
          if (p == 0) projects.add(owner, org, project, member);
        }
      }
      try (var s =
          c.prepareStatement(
              "insert into app.tasks(id,organization_id,project_id,title,status,priority,due_date) select gen_random_uuid(),p.organization_id,p.id,'Measured task '||n,case when n%3=0 then 'DONE' when n%3=1 then 'TODO' else 'IN_PROGRESS' end,'MEDIUM',current_date-1 from app.projects p cross join generate_series(1,100) n where p.id=any(?)")) {
        s.setArray(1, c.createArrayOf("uuid", projectIds.toArray()));
        assertThat(s.executeUpdate()).isEqualTo(10000);
      }
    }
    var ownerBrowser = new ApiBrowser(port);
    assertThat(ownerBrowser.login(owner + "@example.test", "Measured-Portfolio-2026!"))
        .isEqualTo(200);
    var memberBrowser = new ApiBrowser(port);
    assertThat(memberBrowser.login(member + "@example.test", "Measured-Portfolio-2026!"))
        .isEqualTo(200);
    var json = JsonMapper.builder().build();
    List<Double> dashboardMs = new ArrayList<>(),
        taskPageMs = new ArrayList<>(),
        argonMs = new ArrayList<>();
    for (int i = 0; i < 50; i++) {
      UUID org = orgs.get(i % 10);
      long start = System.nanoTime();
      var response = ownerBrowser.json("GET", "/api/v1/organizations/" + org + "/dashboard", null);
      dashboardMs.add((System.nanoTime() - start) / 1_000_000.0);
      assertThat(response.statusCode()).isEqualTo(200);
      var counts = json.readTree(response.body());
      assertThat(counts.path("activeProjects").asInt()).isEqualTo(10);
      assertThat(
              counts.path("todo").asInt()
                  + counts.path("inProgress").asInt()
                  + counts.path("done").asInt())
          .isEqualTo(1000);
      start = System.nanoTime();
      response =
          memberBrowser.json(
              "GET",
              "/api/v1/organizations/"
                  + org
                  + "/projects/"
                  + projectIds.get((i % 10) * 10)
                  + "/tasks?size=25",
              null);
      taskPageMs.add((System.nanoTime() - start) / 1_000_000.0);
      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(json.readTree(response.body()).path("items").size()).isEqualTo(25);
    }
    for (UUID org : orgs) {
      var response = memberBrowser.json("GET", "/api/v1/organizations/" + org + "/dashboard", null);
      assertThat(json.readTree(response.body()).path("activeProjects").asInt()).isEqualTo(1);
    }
    for (int i = 0; i < 10; i++) {
      long start = System.nanoTime();
      String hash = encoder.encode("Measured-Argon-2026!");
      assertThat(encoder.matches("Measured-Argon-2026!", hash)).isTrue();
      argonMs.add((System.nanoTime() - start) / 1_000_000.0);
    }
    var report =
        Map.of(
            "fixture",
            Map.of(
                "organizations",
                10,
                "projects",
                100,
                "tasks",
                10000,
                "webPoolSize",
                1,
                "dashboardSamples",
                50,
                "taskPageSamples",
                50,
                "argonEncodeAndVerifySamples",
                10),
            "dashboard",
            summary(dashboardMs),
            "taskPage",
            summary(taskPageMs),
            "argonEncodeAndVerify",
            summary(argonMs),
            "runtime",
            System.getProperty("java.version"),
            "limits",
            "Local test fixture, sequential HTTP samples, no production capacity or SLA claim");
    Files.createDirectories(Path.of("target"));
    Files.writeString(
        Path.of("target/performance.json"),
        json.writerWithDefaultPrettyPrinter().writeValueAsString(report));
  }

  private Map<String, Double> summary(List<Double> values) {
    var sorted = values.stream().sorted().toList();
    return Map.of(
        "p50Ms",
        sorted.get(sorted.size() / 2),
        "p95Ms",
        sorted.get((int) Math.ceil(sorted.size() * .95) - 1),
        "maxMs",
        sorted.getLast());
  }
}
