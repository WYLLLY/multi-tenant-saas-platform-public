package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.identity.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest
class AbuseProtectionTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Autowired PersistentRateLimiter limiter;
  @Autowired JdbcTemplate jdbc;
  @Autowired IdentityMaintenance maintenance;

  @BeforeEach
  void clear() {
    jdbc.update("delete from identity.rate_limit_buckets");
  }

  @Test
  void limitedIpCannotAllocateUnlimitedIdentityBuckets() {
    for (int i = 0; i < 30; i++) limiter.login("account" + i + "@example.test", "198.51.100.25");
    for (int i = 30; i < 35; i++) {
      final int number = i;
      assertThatThrownBy(() -> limiter.login("account" + number + "@example.test", "198.51.100.25"))
          .isInstanceOf(com.acme.saas.platform.web.ApiFailure.class);
    }
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.rate_limit_buckets where bucket_key like 'LOGIN_EMAIL_%'",
                Integer.class))
        .isEqualTo(30);
  }

  @Test
  void cleanupExpiresTechnicalDataInBoundedBatches() throws Exception {
    UUID user = UUID.randomUUID(), token = UUID.randomUUID();
    limiter.login("live@example.test", "198.51.100.30");
    try (var c = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(
          c,
          "insert into identity.users(id,email,display_name,password_hash) values ('"
              + user
              + "','"
              + user
              + "@example.test','Cleanup','unusable')");
      OrganizationSqlTest.sql(
          c,
          "insert into identity.tokens(id,user_id,purpose,token_hash,generation,created_at,expires_at) values ('"
              + token
              + "','"
              + user
              + "','RESET',decode('"
              + HexFormat.of().formatHex(AccountService.hash(token.toString()))
              + "','hex'),'"
              + UUID.randomUUID()
              + "',clock_timestamp()-interval '10 days',clock_timestamp()-interval '9 days')");
      OrganizationSqlTest.sql(
          c,
          "insert into identity.auth_sessions(id,user_id,security_version,created_at,expires_at) values ('"
              + UUID.randomUUID()
              + "','"
              + user
              + "',0,clock_timestamp()-interval '10 days',clock_timestamp()-interval '9 days')");
      OrganizationSqlTest.sql(
          c,
          "insert into identity.rate_limit_buckets(bucket_key,window_start,attempts,expires_at) select 'expired-'||n,clock_timestamp(),1,clock_timestamp()-interval '1 hour' from generate_series(1,510) n");
    }
    assertThat(maintenance.cleanBatch()).isGreaterThanOrEqualTo(502);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.rate_limit_buckets where bucket_key like 'expired-%'",
                Integer.class))
        .isEqualTo(10);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.rate_limit_buckets where bucket_key like 'LOGIN_%'",
                Integer.class))
        .isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.tokens where id=?", Integer.class, token))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.auth_sessions where user_id=?", Integer.class, user))
        .isZero();
  }
}
