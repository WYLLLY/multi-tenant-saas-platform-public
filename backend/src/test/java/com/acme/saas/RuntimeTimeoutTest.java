package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RuntimeTimeoutTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry p) {
    PostgresFixture.configure(p);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;

  @Test
  void everyPooledConnectionHasBoundedLockAndStatementTimeouts() {
    assertThat(jdbc.queryForObject("show lock_timeout", String.class)).isEqualTo("2s");
    assertThat(jdbc.queryForObject("show statement_timeout", String.class)).isEqualTo("10s");
  }

  @Test
  void loginBlockedByAccountLockReleasesThePoolWithUnavailable() throws Exception {
    UUID id = UUID.randomUUID();
    String email = id + "@example.test";
    jdbc.update(
        "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
        id,
        email,
        "Timeout test",
        encoder.encode("Timeout-Portfolio-2026!"));
    var browser = new ApiBrowser(port);
    browser.refresh();
    try (var blocker = OrganizationSqlTest.admin();
        var executor = Executors.newSingleThreadExecutor()) {
      blocker.setAutoCommit(false);
      OrganizationSqlTest.sql(
          blocker, "select id from identity.users where id='" + id + "' for update");
      var future =
          CompletableFuture.supplyAsync(
              () -> {
                try {
                  return browser.login(email, "Timeout-Portfolio-2026!");
                } catch (Exception e) {
                  throw new CompletionException(e);
                }
              },
              executor);
      try {
        org.awaitility.Awaitility.await()
            .atMost(Duration.ofSeconds(3))
            .until(
                () -> {
                  try (var observer = OrganizationSqlTest.admin();
                      var s = observer.createStatement();
                      var r =
                          s.executeQuery(
                              "select count(*) from pg_stat_activity where usename='app_web' and cardinality(pg_blocking_pids(pid))>0")) {
                    r.next();
                    return r.getInt(1) > 0;
                  }
                });
        boolean completed;
        try {
          org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).until(future::isDone);
          completed = true;
        } catch (org.awaitility.core.ConditionTimeoutException timeout) {
          completed = false;
        }
        assertThat(completed)
            .as("Blocked login must terminate without releasing the blocker")
            .isTrue();
        assertThat(future.get()).isEqualTo(503);
      } finally {
        blocker.rollback();
        future.get(10, TimeUnit.SECONDS);
      }
    }
    assertThat(jdbc.queryForObject("select 1", Integer.class)).isEqualTo(1);
  }
}
