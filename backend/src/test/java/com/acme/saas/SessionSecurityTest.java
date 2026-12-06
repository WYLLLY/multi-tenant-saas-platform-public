package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionSecurityTest {
  static final String PASSWORD = "Correct-Horse-2026";
  static final JsonMapper JSON = JsonMapper.builder().build();

  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
    r.add("spring.datasource.hikari.maximum-pool-size", () -> 4);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  @Autowired ControlledEncoder encoder;
  @Autowired com.acme.saas.identity.AccountService accounts;
  @Autowired com.acme.saas.identity.IdentityService identity;
  @Autowired org.springframework.transaction.PlatformTransactionManager manager;
  @Autowired DelayFilter delay;
  UUID user;
  String email;

  @TestConfiguration
  static class EncoderConfig {
    @Bean
    DelayFilter delayFilter() {
      return new DelayFilter();
    }

    @Bean
    @Primary
    ControlledEncoder controlledEncoder() {
      return new ControlledEncoder();
    }
  }

  static class ControlledEncoder implements PasswordEncoder {
    final PasswordEncoder delegate =
        new DelegatingPasswordEncoder(
            "argon2id", Map.of("argon2id", new Argon2PasswordEncoder(16, 32, 1, 19456, 2)));
    volatile CountDownLatch verified, release;
    final java.util.concurrent.atomic.AtomicInteger encodings =
        new java.util.concurrent.atomic.AtomicInteger();

    public String encode(CharSequence value) {
      encodings.incrementAndGet();
      return delegate.encode(value);
    }

    public boolean matches(CharSequence value, String hash) {
      boolean valid = delegate.matches(value, hash);
      if (valid && verified != null) {
        verified.countDown();
        try {
          if (!release.await(10, TimeUnit.SECONDS))
            throw new IllegalStateException("test barrier timeout");
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
      }
      return valid;
    }
  }

  @BeforeEach
  void seed() {
    delay.ready = null;
    delay.release = null;
    encoder.verified = null;
    encoder.release = null;
    jdbc.update("delete from identity.rate_limit_buckets");
    user = UUID.randomUUID();
    email = user + "@example.test";
    jdbc.update(
        "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
        user,
        email,
        "Session test",
        encoder.encode(PASSWORD));
  }

  final class Browser {
    final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
    final HttpClient http =
        HttpClient.newBuilder()
            .cookieHandler(cookies)
            .connectTimeout(Duration.ofSeconds(3))
            .build();
    String csrf;

    HttpResponse<String> call(String method, String path, String body, boolean token)
        throws Exception {
      var request =
          HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
              .timeout(Duration.ofSeconds(15));
      if (token && csrf != null) request.header("X-CSRF-TOKEN", csrf);
      if (body != null) request.header("Content-Type", "application/x-www-form-urlencoded");
      return http.send(
          request
              .method(
                  method,
                  body == null
                      ? HttpRequest.BodyPublishers.noBody()
                      : HttpRequest.BodyPublishers.ofString(body))
              .build(),
          HttpResponse.BodyHandlers.ofString());
    }

    void refresh() throws Exception {
      var response = call("GET", "/api/v1/auth/csrf", null, false);
      assertThat(response.statusCode()).isEqualTo(200);
      csrf = JSON.readTree(response.body()).path("token").asText();
      assertThat(csrf).isNotBlank();
    }

    HttpResponse<String> login(String password) throws Exception {
      return call(
          "POST",
          "/api/v1/auth/login",
          "email="
              + URLEncoder.encode(email, StandardCharsets.UTF_8)
              + "&password="
              + URLEncoder.encode(password, StandardCharsets.UTF_8),
          true);
    }

    String cookie() {
      return cookies.getCookieStore().getCookies().stream()
          .filter(c -> c.getName().equals("SAAS_TEST_SESSION"))
          .findFirst()
          .orElseThrow()
          .getValue();
    }
  }

  Browser authenticated() throws Exception {
    var b = new Browser();
    b.refresh();
    assertThat(b.login(PASSWORD).statusCode()).isEqualTo(200);
    return b;
  }

  @Test
  void csrfCookieAndAuthenticationAreRealAndRotate() throws Exception {
    var b = new Browser();
    b.refresh();
    String before = b.cookie();
    assertThat(b.login(PASSWORD).statusCode()).isEqualTo(200);
    assertThat(b.cookie()).isNotEqualTo(before);
    var me = b.call("GET", "/api/v1/me", null, false);
    assertThat(me.statusCode()).isEqualTo(200);
    assertThat(me.body())
        .contains(email)
        .doesNotContain("password", "securityVersion", "authSessionId");
    assertThat(b.call("POST", "/api/v1/auth/logout-all", null, true).statusCode()).isEqualTo(403);
    b.refresh();
    assertThat(b.call("POST", "/api/v1/auth/logout-all", null, true).statusCode()).isEqualTo(204);
    assertThat(b.call("GET", "/api/v1/me", null, false).statusCode()).isEqualTo(401);
  }

  @Test
  void mutationsWithoutCsrfFailAndWrongPasswordCannotCreateRegistry() throws Exception {
    var b = new Browser();
    assertThat(b.call("POST", "/api/v1/auth/login", "email=bad&password=bad", false).statusCode())
        .isEqualTo(403);
    b.refresh();
    assertThat(b.login("Wrong-password-2026").statusCode()).isEqualTo(401);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.auth_sessions where user_id=?", Integer.class, user))
        .isZero();
  }

  @Test
  void logoutRevokesRegistryAndOldCookieCannotResurrectIt() throws Exception {
    var b = authenticated();
    String old = b.cookie();
    b.refresh();
    assertThat(b.call("POST", "/api/v1/auth/logout", null, true).statusCode()).isEqualTo(204);
    assertThat(
            jdbc.queryForObject(
                "select revoked_at is not null from identity.auth_sessions where user_id=?",
                Boolean.class,
                user))
        .isTrue();
    var response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me"))
                    .header("Cookie", "SAAS_TEST_SESSION=" + old)
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.discarding());
    assertThat(response.statusCode()).isEqualTo(401);
  }

  @Test
  void absoluteExpiryAndAccountEpochAreCheckedOnEveryRequest() throws Exception {
    var b = authenticated();
    try (var admin =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(),
            "app_migrator",
            PostgresFixture.MIGRATOR_PASSWORD)) {
      var statement =
          admin.prepareStatement(
              "update identity.auth_sessions set created_at=clock_timestamp()-interval '13 hours',expires_at=clock_timestamp()-interval '1 minute' where user_id=?");
      statement.setObject(1, user);
      statement.executeUpdate();
    }
    assertThat(b.call("GET", "/api/v1/me", null, false).statusCode()).isEqualTo(401);
    b = authenticated();
    jdbc.update("update identity.users set security_version=security_version+1 where id=?", user);
    assertThat(b.call("GET", "/api/v1/me", null, false).statusCode()).isEqualTo(401);
  }

  @Test
  void idleExpiryAndResetRequiredBlockAccess() throws Exception {
    var b = authenticated();
    jdbc.update(
        "update identity.auth_sessions set last_seen_at=clock_timestamp()-interval '31 minutes' where user_id=?",
        user);
    assertThat(b.call("GET", "/api/v1/me", null, false).statusCode()).isEqualTo(401);
    jdbc.update("update identity.users set must_reset_password=true where id=?", user);
    b = new Browser();
    b.refresh();
    assertThat(b.login(PASSWORD).statusCode()).isEqualTo(401);
  }

  @Test
  void persistentAccountLimitCountsEachAttemptOnce() throws Exception {
    var b = new Browser();
    b.refresh();
    for (int i = 0; i < 5; i++)
      assertThat(b.login("Wrong-password-2026").statusCode()).isEqualTo(401);
    assertThat(b.login("Wrong-password-2026").statusCode()).isEqualTo(429);
    assertThat(
            jdbc.queryForObject(
                "select bool_and(bucket_key not like ?) from identity.rate_limit_buckets",
                Boolean.class,
                "%" + email + "%"))
        .isTrue();
  }

  @Test
  void oldVerifiedCredentialsCannotAdoptANewAccountEpoch() throws Exception {
    var b = new Browser();
    b.refresh();
    encoder.verified = new CountDownLatch(1);
    encoder.release = new CountDownLatch(1);
    try (var executor = Executors.newSingleThreadExecutor()) {
      var login = executor.submit(() -> b.login(PASSWORD));
      try {
        assertThat(encoder.verified.await(8, TimeUnit.SECONDS)).isTrue();
        try (var web =
            DriverManager.getConnection(
                PostgresFixture.POSTGRES.getJdbcUrl(), "app_web", PostgresFixture.WEB_PASSWORD)) {
          web.setAutoCommit(false);
          var lock = web.prepareStatement("select id from identity.users where id=? for update");
          lock.setObject(1, user);
          lock.executeQuery().close();
          var update =
              web.prepareStatement(
                  "update identity.users set password_hash=?,security_version=security_version+1 where id=?");
          update.setString(1, encoder.encode("New-Password-2026"));
          update.setObject(2, user);
          update.executeUpdate();
          web.commit();
        }
      } finally {
        encoder.release.countDown();
      }
      assertThat(login.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(401);
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from identity.auth_sessions where user_id=?",
                  Integer.class,
                  user))
          .isZero();
    }
  }

  static class DelayFilter extends org.springframework.web.filter.OncePerRequestFilter
      implements org.springframework.core.Ordered {
    volatile CountDownLatch ready, release;

    public int getOrder() {
      return org.springframework.core.Ordered.HIGHEST_PRECEDENCE + 1;
    }

    protected void doFilterInternal(
        jakarta.servlet.http.HttpServletRequest request,
        jakarta.servlet.http.HttpServletResponse response,
        jakarta.servlet.FilterChain chain)
        throws java.io.IOException, jakarta.servlet.ServletException {
      chain.doFilter(request, response);
      if (ready != null
          && request.getRequestURI().equals("/api/v1/auth/login")
          && response.getStatus() == 200) {
        ready.countDown();
        try {
          if (!release.await(12, TimeUnit.SECONDS))
            throw new IllegalStateException("response barrier timeout");
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(e);
        }
      }
    }
  }

  @Test
  void realResetCommitsBetweenPasswordVerificationAndSessionDecision() throws Exception {
    accounts.request(email, "RESET");
    String reset = AccountFlowTest.tokenFor(email, "RESET");
    var loginBrowser = new ApiBrowser(port);
    loginBrowser.refresh();
    var resetBrowser = new ApiBrowser(port);
    resetBrowser.refresh();
    encoder.verified = new CountDownLatch(1);
    encoder.release = new CountDownLatch(1);
    try (var executor = Executors.newSingleThreadExecutor()) {
      var login =
          executor.submit(
              () ->
                  loginBrowser.request(
                      "POST",
                      "/api/v1/auth/login",
                      "email="
                          + URLEncoder.encode(email, StandardCharsets.UTF_8)
                          + "&password="
                          + PASSWORD,
                      "application/x-www-form-urlencoded"));
      try {
        assertThat(encoder.verified.await(8, TimeUnit.SECONDS)).isTrue();
        assertThat(
                resetBrowser
                    .json(
                        "POST",
                        "/api/v1/auth/reset-password",
                        Map.of("token", reset, "password", "New-Password-2026"))
                    .statusCode())
            .isEqualTo(204);
      } finally {
        encoder.release.countDown();
      }
      assertThat(login.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(401);
    }
    encoder.verified = null;
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.auth_sessions where user_id=?", Integer.class, user))
        .isZero();
    assertThat(loginBrowser.json("GET", "/api/v1/me", null).statusCode()).isEqualTo(401);
    assertThat(resetBrowser.login(email, PASSWORD)).isEqualTo(401);
    assertThat(resetBrowser.login(email, "New-Password-2026")).isEqualTo(200);
  }

  static java.sql.Connection admin() throws Exception {
    return DriverManager.getConnection(
        PostgresFixture.POSTGRES.getJdbcUrl(),
        PostgresFixture.POSTGRES.getUsername(),
        PostgresFixture.POSTGRES.getPassword());
  }

  static void awaitSql(java.sql.Connection admin, String predicate) throws Exception {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
    while (System.nanoTime() < deadline) {
      try (var r = admin.createStatement().executeQuery(predicate)) {
        if (r.next() && r.getBoolean(1)) return;
      }
    }
    throw new AssertionError("Observable database wait did not occur");
  }

  @Test
  void resetWaitsForCommittedLoginAndDelayedCookieCannotRestoreAccess() throws Exception {
    accounts.request(email, "RESET");
    String reset = AccountFlowTest.tokenFor(email, "RESET");
    var loginBrowser = new ApiBrowser(port);
    loginBrowser.refresh();
    var resetBrowser = new ApiBrowser(port);
    resetBrowser.refresh();
    delay.ready = new CountDownLatch(1);
    delay.release = new CountDownLatch(1);
    try (var admin = admin();
        var executor = Executors.newFixedThreadPool(2)) {
      admin.createStatement().execute("select pg_advisory_lock(9412054)");
      admin
          .createStatement()
          .execute(
              "create function identity.test_login_barrier() returns trigger language plpgsql as $$ begin if NEW.user_id='"
                  + user
                  + "'::uuid then perform pg_advisory_xact_lock(9412054); end if; return NEW; end $$");
      admin
          .createStatement()
          .execute(
              "create trigger test_login_barrier before insert on identity.auth_sessions for each row execute function identity.test_login_barrier()");
      var login =
          executor.submit(
              () ->
                  loginBrowser.request(
                      "POST",
                      "/api/v1/auth/login",
                      "email="
                          + URLEncoder.encode(email, StandardCharsets.UTF_8)
                          + "&password="
                          + PASSWORD,
                      "application/x-www-form-urlencoded"));
      java.util.concurrent.Future<java.net.http.HttpResponse<String>> resetting = null;
      try {
        awaitSql(
            admin,
            "select exists(select 1 from pg_stat_activity where usename='app_web' and wait_event='advisory')");
        resetting =
            executor.submit(
                () ->
                    resetBrowser.json(
                        "POST",
                        "/api/v1/auth/reset-password",
                        Map.of("token", reset, "password", "New-Password-2026")));
        awaitSql(
            admin,
            "select count(*)>=2 from pg_stat_activity where usename='app_web' and cardinality(pg_blocking_pids(pid))>0");
        admin.createStatement().execute("select pg_advisory_unlock(9412054)");
        assertThat(delay.ready.await(8, TimeUnit.SECONDS)).isTrue();
        assertThat(resetting.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        assertThat(login.isDone()).isFalse();
      } finally {
        admin.createStatement().execute("select pg_advisory_unlock(9412054)");
        delay.release.countDown();
      }
      assertThat(login.get(8, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
      assertThat(loginBrowser.json("GET", "/api/v1/me", null).statusCode()).isEqualTo(401);
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from identity.auth_sessions where user_id=? and security_version=0 and revoked_at is not null",
                  Integer.class,
                  user))
          .isEqualTo(1);
      admin.createStatement().execute("drop trigger test_login_barrier on identity.auth_sessions");
      admin.createStatement().execute("drop function identity.test_login_barrier()");
    }
  }

  @Test
  void rolledBackResetKeepsOriginalCredentialsAndTokenValid() throws Exception {
    accounts.request(email, "RESET");
    String reset = AccountFlowTest.tokenFor(email, "RESET");
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () ->
                new org.springframework.transaction.support.TransactionTemplate(manager)
                    .executeWithoutResult(
                        status -> {
                          accounts.consume(reset, "New-Password-2026", "RESET");
                          throw new IllegalStateException("rollback test");
                        }))
        .isInstanceOf(IllegalStateException.class);
    var b = new ApiBrowser(port);
    assertThat(b.login(email, PASSWORD)).isEqualTo(200);
    assertThat(
            jdbc.queryForObject(
                "select security_version from identity.users where id=?", Long.class, user))
        .isZero();
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/reset-password",
                    Map.of("token", reset, "password", "New-Password-2026"))
                .statusCode())
        .isEqualTo(204);
  }

  @Test
  void loginAThenBCreatesNewBindingAndDoesNotInheritA() throws Exception {
    var b = authenticated();
    UUID a =
        jdbc.queryForObject(
            "select id from identity.auth_sessions where user_id=?", UUID.class, user);
    UUID second = UUID.randomUUID();
    String secondEmail = second + "@example.test";
    jdbc.update(
        "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
        second,
        secondEmail,
        "Second",
        encoder.encode(PASSWORD));
    b.refresh();
    var r =
        b.call(
            "POST",
            "/api/v1/auth/login",
            "email="
                + URLEncoder.encode(secondEmail, StandardCharsets.UTF_8)
                + "&password="
                + PASSWORD,
            true);
    assertThat(r.statusCode()).isEqualTo(200);
    assertThat(b.call("GET", "/api/v1/me", null, false).body())
        .contains(secondEmail)
        .doesNotContain(email);
    UUID grant =
        jdbc.queryForObject(
            "select id from identity.auth_sessions where user_id=?", UUID.class, second);
    assertThat(grant).isNotEqualTo(a);
    jdbc.update("update identity.auth_sessions set revoked_at=clock_timestamp() where id=?", grant);
    assertThat(b.call("GET", "/api/v1/me", null, false).statusCode()).isEqualTo(401);
  }

  @Test
  void validCsrfDoesNotPermitForeignOrigin() throws Exception {
    var b = new ApiBrowser(port);
    b.refresh();
    var response =
        b.http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login"))
                .header("Origin", "https://attacker.example")
                .header("X-CSRF-TOKEN", b.csrf)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        "email="
                            + URLEncoder.encode(email, StandardCharsets.UTF_8)
                            + "&password="
                            + PASSWORD))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.auth_sessions where user_id=?", Integer.class, user))
        .isZero();
  }

  @Test
  void closedTokenIsRejectedBeforeExpensiveEncodingAndConsumptionIsLimited() throws Exception {
    accounts.request(email, "RESET");
    String token = AccountFlowTest.tokenFor(email, "RESET");
    accounts.consume(token, "New-Password-2026", "RESET");
    int before = encoder.encodings.get();
    var b = new ApiBrowser(port);
    b.refresh();
    for (int i = 0; i < 5; i++)
      assertThat(
              b.json(
                      "POST",
                      "/api/v1/auth/reset-password",
                      Map.of("token", token, "password", "Other-Password-2026"))
                  .statusCode())
          .isEqualTo(400);
    assertThat(encoder.encodings).hasValue(before);
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/reset-password",
                    Map.of("token", token, "password", "Other-Password-2026"))
                .statusCode())
        .isEqualTo(429);
  }

  @Test
  void registryInsertFailureCannotPublishAuthentication() throws Exception {
    try (var c = admin()) {
      OrganizationSqlTest.sql(
          c,
          "create function identity.test_registry_failure() returns trigger language plpgsql as $$ begin if NEW.user_id='"
              + user
              + "' then raise exception 'test failure' using errcode='23514'; end if; return NEW; end $$");
      OrganizationSqlTest.sql(
          c,
          "create trigger test_registry_failure before insert on identity.auth_sessions for each row execute function identity.test_registry_failure()");
      try {
        var b = new Browser();
        b.refresh();
        assertThat(b.login(PASSWORD).statusCode()).isEqualTo(503);
        assertThat(b.call("GET", "/api/v1/me", null, false).statusCode()).isEqualTo(401);
        assertThat(
                jdbc.queryForObject(
                    "select count(*) from identity.auth_sessions where user_id=?",
                    Integer.class,
                    user))
            .isZero();
      } finally {
        OrganizationSqlTest.sql(c, "drop trigger test_registry_failure on identity.auth_sessions");
        OrganizationSqlTest.sql(c, "drop function identity.test_registry_failure()");
      }
    }
  }

  @Test
  void principalBindingCannotUseAnotherUserOrSecurityEpoch() throws Exception {
    authenticated();
    UUID registry =
        jdbc.queryForObject(
            "select id from identity.auth_sessions where user_id=?", UUID.class, user);
    UUID other = UUID.randomUUID();
    jdbc.update(
        "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
        other,
        other + "@example.test",
        "Other",
        encoder.encode(PASSWORD));
    assertThat(identity.validate(new com.acme.saas.identity.AuthenticatedUser(other, registry, 0)))
        .isFalse();
    assertThat(identity.validate(new com.acme.saas.identity.AuthenticatedUser(user, registry, 1)))
        .isFalse();
    assertThat(identity.validate(new com.acme.saas.identity.AuthenticatedUser(user, registry, 0)))
        .isTrue();
  }

  @Test
  void latePersistenceOfPreLogoutHttpSessionCannotResurrectAuthorization() throws Exception {
    var b = authenticated();
    String cookie = b.cookie();
    try (var c = admin()) {
      OrganizationSqlTest.sql(
          c,
          "create temporary table saved_session as select * from identity.spring_session where principal_name='"
              + user
              + "'");
      assertThat(OrganizationSqlTest.count(c, "select count(*) from saved_session")).isEqualTo(1);
      OrganizationSqlTest.sql(
          c,
          "create temporary table saved_attributes as select a.* from identity.spring_session_attributes a join saved_session s on s.primary_id=a.session_primary_id");
      b.refresh();
      assertThat(b.call("POST", "/api/v1/auth/logout", null, true).statusCode()).isEqualTo(204);
      OrganizationSqlTest.sql(c, "insert into identity.spring_session select * from saved_session");
      OrganizationSqlTest.sql(
          c, "insert into identity.spring_session_attributes select * from saved_attributes");
      var response =
          HttpClient.newHttpClient()
              .send(
                  HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me"))
                      .header("Cookie", "SAAS_TEST_SESSION=" + cookie)
                      .GET()
                      .build(),
                  HttpResponse.BodyHandlers.discarding());
      assertThat(response.statusCode()).isEqualTo(401);
    }
  }

  @Test
  void unrecognizedStoredPrincipalFailsClosedBeforeControllers() throws Exception {
    var b = authenticated();
    var context =
        new org.springframework.security.core.context.SecurityContextImpl(
            org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                .authenticated("unexpected-principal", null, java.util.List.of()));
    var bytes = new java.io.ByteArrayOutputStream();
    try (var stream = new java.io.ObjectOutputStream(bytes)) {
      stream.writeObject(context);
    }
    jdbc.update(
        "update identity.spring_session_attributes set attribute_bytes=? where attribute_name='SPRING_SECURITY_CONTEXT' and session_primary_id in(select primary_id from identity.spring_session where principal_name=?)",
        bytes.toByteArray(),
        user.toString());
    assertThat(b.call("GET", "/api/v1/me", null, false).statusCode()).isEqualTo(401);
  }
}
