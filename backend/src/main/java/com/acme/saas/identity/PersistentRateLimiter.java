package com.acme.saas.identity;

import com.acme.saas.platform.web.ApiFailure;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class PersistentRateLimiter {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final byte[] key;

  public PersistentRateLimiter(
      JdbcTemplate jdbc,
      PlatformTransactionManager manager,
      @Value("${app.rate-limit-key}") String key) {
    this.jdbc = jdbc;
    this.tx = new TransactionTemplate(manager);
    this.key = HexFormat.of().parseHex(key);
    if (this.key.length < 32)
      throw new IllegalStateException("A 256-bit rate-limit key is required");
  }

  public void login(String email, String address) {
    hit("LOGIN", email, address, 60, 5, 30);
  }

  public void account(String action, String email, String address) {
    hit(action, email, address, 3600, 5, 20);
  }

  public void consume(String purpose, String token, String address) {
    hit("CONSUME_" + purpose, token, address, 3600, 5, 20);
  }

  private void hit(
      String action, String email, String address, int seconds, int accountMax, int ipMax) {
    boolean limited =
        Boolean.TRUE.equals(
            tx.execute(
                status -> {
                  int ip = bucket(action + "_IP_" + hash(address), seconds);
                  if (ip > ipMax) return true;
                  int account = bucket(action + "_EMAIL_" + hash(email), seconds);
                  return account > accountMax;
                }));
    // Throw only after commit: a rejected attempt must not roll back its counter.
    if (limited) throw new ApiFailure(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED");
  }

  private int bucket(String key, int seconds) {
    return jdbc.queryForObject(
        """
      insert into identity.rate_limit_buckets(bucket_key,window_start,attempts,expires_at)
      values (?,to_timestamp(floor(extract(epoch from clock_timestamp())/?)*?),1,clock_timestamp()+interval '2 days')
      on conflict(bucket_key,window_start) do update set attempts=identity.rate_limit_buckets.attempts+1
      returning attempts
      """,
        Integer.class,
        key,
        seconds,
        seconds);
  }

  private String hash(String value) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(key, "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException("HMAC unavailable", e);
    }
  }
}
