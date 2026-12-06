package com.acme.saas.platform.observability;

import io.micrometer.core.instrument.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
public class OperationalMetrics {
  public OperationalMetrics(MeterRegistry registry, JdbcTemplate jdbc) {
    for (String state :
        java.util.List.of("PENDING", "PROCESSING", "SENT", "FAILED", "CANCELLED", "EXPIRED"))
      Gauge.builder(
              "saas.outbox.jobs",
              jdbc,
              source -> {
                try {
                  return source
                      .queryForObject(
                          "select count(*) from delivery.email_outbox where state=?",
                          Long.class,
                          state)
                      .doubleValue();
                } catch (org.springframework.dao.DataAccessException unavailable) {
                  return Double.NaN;
                }
              })
          .tag("state", state)
          .description("Sanitized global delivery-state counts, internal management only")
          .register(registry);
  }
}
