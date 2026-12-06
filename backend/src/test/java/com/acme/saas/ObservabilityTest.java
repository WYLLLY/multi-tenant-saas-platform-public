package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "management.server.port=0",
      "management.endpoints.web.exposure.include=health,metrics"
    })
class ObservabilityTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry p) {
    PostgresFixture.configure(p);
  }

  @Value("${local.server.port}")
  int port;

  @Value("${local.management.port}")
  int managementPort;

  @Autowired MeterRegistry metrics;
  @Autowired JdbcTemplate jdbc;

  HttpResponse<String> get(int p, String path) throws Exception {
    return HttpClient.newHttpClient()
        .send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + p + path)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void managementMetricsAreAvailableOnlyOnTheDedicatedInternalPort() throws Exception {
    var internal = get(managementPort, "/actuator/metrics");
    assertThat(internal.statusCode()).isEqualTo(200);
    assertThat(internal.body()).contains("http.server.requests", "hikaricp.connections");
    assertThat(get(port, "/actuator/metrics").statusCode()).isEqualTo(401);
  }

  @Test
  void httpOutcomeMetricsUseOnlyBoundedLabels() throws Exception {
    get(port, "/api/v1/unknown-" + java.util.UUID.randomUUID());
    org.awaitility.Awaitility.await()
        .atMost(java.time.Duration.ofSeconds(3))
        .untilAsserted(
            () -> assertThat(metrics.find("saas.http.responses").counters()).isNotEmpty());
    var counters = metrics.find("saas.http.responses").counters();
    assertThat(counters).isNotEmpty();
    for (var counter : counters) {
      assertThat(counter.getId().getTags()).hasSize(1);
      assertThat(counter.getId().getTag("outcome"))
          .isIn("SUCCESS", "CLIENT_ERROR", "SERVER_ERROR", "CONFLICT");
    }
  }

  @Test
  void outboxMetricsCountOnlySanitizedStates() {
    for (String state :
        java.util.List.of("PENDING", "PROCESSING", "SENT", "FAILED", "CANCELLED", "EXPIRED")) {
      var gauge = metrics.find("saas.outbox.jobs").tag("state", state).gauge();
      assertThat(gauge).isNotNull();
      assertThat(gauge.value())
          .isEqualTo(
              jdbc.queryForObject(
                      "select count(*) from delivery.email_outbox where state=?", Long.class, state)
                  .doubleValue());
    }
  }
}
