package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import java.sql.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountFlowTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;
  String email;

  @BeforeEach
  void setup() {
    email = UUID.randomUUID() + "@example.test";
    jdbc.update("delete from identity.rate_limit_buckets");
  }

  ApiBrowser browser() throws Exception {
    var b = new ApiBrowser(port);
    b.refresh();
    return b;
  }

  String token(String purpose) throws Exception {
    return tokenFor(email, purpose);
  }

  static String tokenFor(String email, String purpose) throws Exception {
    try (var c =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(),
            "app_migrator",
            PostgresFixture.MIGRATOR_PASSWORD)) {
      var s =
          c.prepareStatement(
              "select e.nonce,e.payload from delivery.email_outbox e join identity.tokens t on t.id=e.reference_id join identity.users u on u.id=t.user_id where u.email=? and t.purpose=? and t.state='PENDING'");
      s.setString(1, email);
      s.setString(2, purpose);
      try (var r = s.executeQuery()) {
        assertThat(r.next()).isTrue();
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
            Cipher.DECRYPT_MODE,
            new SecretKeySpec(java.util.HexFormat.of().parseHex("22".repeat(32)), "AES"),
            new GCMParameterSpec(128, r.getBytes(1)));
        var payload =
            ApiBrowser.JSON.readTree(
                new String(cipher.doFinal(r.getBytes(2)), java.nio.charset.StandardCharsets.UTF_8));
        String text = payload.path("text").asText();
        return text.substring(text.indexOf("#token=") + 7).strip();
      }
    }
  }

  void register(ApiBrowser b) throws Exception {
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/register",
                    Map.of("email", email, "displayName", "Account test"))
                .statusCode())
        .isEqualTo(202);
  }

  @Test
  void registrationRequiresProofAndSetsCredentialsOnlyAtVerification() throws Exception {
    var b = browser();
    register(b);
    String token = token("VERIFICATION");
    assertThat(b.login(email, "Correct-Horse-2026")).isEqualTo(401);
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/verify-email",
                    Map.of("token", token, "password", "Correct-Horse-2026"))
                .statusCode())
        .isEqualTo(204);
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/verify-email",
                    Map.of("token", token, "password", "Changed-Horse-2026"))
                .statusCode())
        .isEqualTo(400);
    assertThat(b.login(email, "Correct-Horse-2026")).isEqualTo(200);
    register(b);
    assertThat(b.json("GET", "/api/v1/me", null).body()).contains(email);
    assertThat(
            jdbc.queryForObject(
                "select email_verified from identity.users where email=?", Boolean.class, email))
        .isTrue();
  }

  @Test
  void resetRevokesOldSessionsAndIsSingleUse() throws Exception {
    var b = browser();
    register(b);
    String verification = token("VERIFICATION");
    b.json(
        "POST",
        "/api/v1/auth/verify-email",
        Map.of("token", verification, "password", "Correct-Horse-2026"));
    assertThat(b.login(email, "Correct-Horse-2026")).isEqualTo(200);
    var other = browser();
    assertThat(
            other.json("POST", "/api/v1/auth/forgot-password", Map.of("email", email)).statusCode())
        .isEqualTo(202);
    String reset = token("RESET");
    assertThat(
            other
                .json(
                    "POST",
                    "/api/v1/auth/reset-password",
                    Map.of("token", reset, "password", "New-Password-2026"))
                .statusCode())
        .isEqualTo(204);
    assertThat(b.json("GET", "/api/v1/me", null).statusCode()).isEqualTo(401);
    assertThat(
            other
                .json(
                    "POST",
                    "/api/v1/auth/reset-password",
                    Map.of("token", reset, "password", "Another-Password-2026"))
                .statusCode())
        .isEqualTo(400);
    assertThat(other.login(email, "Correct-Horse-2026")).isEqualTo(401);
    assertThat(other.login(email, "New-Password-2026")).isEqualTo(200);
  }

  @Test
  void resendInvalidatesOldTokenAndCancelsItsEncryptedPayload() throws Exception {
    var b = browser();
    register(b);
    String old = token("VERIFICATION");
    assertThat(
            b.json("POST", "/api/v1/auth/resend-verification", Map.of("email", email)).statusCode())
        .isEqualTo(202);
    String fresh = token("VERIFICATION");
    assertThat(fresh).isNotEqualTo(old);
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/verify-email",
                    Map.of("token", old, "password", "Correct-Horse-2026"))
                .statusCode())
        .isEqualTo(400);
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/verify-email",
                    Map.of("token", fresh, "password", "Correct-Horse-2026"))
                .statusCode())
        .isEqualTo(204);
    try (var c =
        DriverManager.getConnection(
            PostgresFixture.POSTGRES.getJdbcUrl(),
            "app_migrator",
            PostgresFixture.MIGRATOR_PASSWORD)) {
      var s =
          c.prepareStatement(
              "select count(*) from delivery.email_outbox e join identity.tokens t on t.id=e.reference_id join identity.users u on u.id=t.user_id where u.email=? and e.payload is not null");
      s.setString(1, email);
      try (var r = s.executeQuery()) {
        r.next();
        assertThat(r.getInt(1)).isZero();
      }
    }
  }

  @Test
  void publicRepliesAreGenericAndValidationDoesNotCreatePartialState() throws Exception {
    var b = browser();
    var unknown = b.json("POST", "/api/v1/auth/forgot-password", Map.of("email", email));
    assertThat(unknown.statusCode()).isEqualTo(202);
    assertThat(
            b.json("POST", "/api/v1/auth/register", Map.of("email", "bad", "displayName", ""))
                .statusCode())
        .isEqualTo(400);
    assertThat(
            b.json(
                    "POST",
                    "/api/v1/auth/reset-password",
                    Map.of("token", "nonsense", "password", "short"))
                .statusCode())
        .isEqualTo(400);
  }
}
