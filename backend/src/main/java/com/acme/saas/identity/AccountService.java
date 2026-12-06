package com.acme.saas.identity;

import com.acme.saas.mail.EmailService;
import com.acme.saas.platform.web.ApiFailure;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AccountService {
  private record Account(UUID id, String email, boolean verified) {}

  private record Token(UUID id, UUID user, String purpose, boolean usable) {}

  private final JdbcTemplate jdbc;
  private final PasswordEncoder encoder;
  private final EmailService emails;
  private final TransactionTemplate tx;
  private final Clock clock;
  private final String origin;
  private final SecureRandom random = new SecureRandom();

  public AccountService(
      JdbcTemplate jdbc,
      PasswordEncoder encoder,
      EmailService emails,
      PlatformTransactionManager manager,
      Clock clock,
      @Value("${app.public-origin}") String origin) {
    var uri = java.net.URI.create(origin);
    if (uri.getHost() == null
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null
        || uri.getUserInfo() != null
        || !(uri.getScheme().equals("http") || uri.getScheme().equals("https"))
        || !(uri.getPath().isEmpty() || uri.getPath().equals("/")))
      throw new IllegalStateException("A fixed public origin is required");
    this.jdbc = jdbc;
    this.encoder = encoder;
    this.emails = emails;
    this.tx = new TransactionTemplate(manager);
    this.clock = clock;
    this.origin = origin.replaceAll("/$", "");
  }

  public void register(String email, String name) {
    String normalized = IdentityService.normalize(email);
    // No attacker-selected password exists before proof of email control.
    String unusable = encoder.encode(UUID.randomUUID().toString());
    tx.executeWithoutResult(
        s -> {
          UUID id = UUID.randomUUID();
          int created =
              jdbc.update(
                  "insert into identity.users(id,email,display_name,password_hash) values (?,?,?,?) on conflict(email) do nothing",
                  id,
                  normalized,
                  name.strip(),
                  unusable);
          if (created == 1) {
            lock(id);
            issue(new Account(id, normalized, false), "VERIFICATION");
          }
        });
  }

  public void request(String email, String purpose) {
    var accounts =
        jdbc.query(
            "select id,email,email_verified from identity.users where email=?",
            (r, n) -> new Account(r.getObject(1, UUID.class), r.getString(2), r.getBoolean(3)),
            IdentityService.normalize(email));
    if (accounts.isEmpty()) return;
    tx.executeWithoutResult(
        s -> {
          Account account = lock(accounts.getFirst().id());
          if ((purpose.equals("VERIFICATION") && !account.verified())
              || (purpose.equals("RESET") && account.verified())) issue(account, purpose);
        });
  }

  public void consume(String raw, String password, String purpose) {
    if (password == null || password.length() < 12 || password.length() > 128) throw invalid();
    byte[] hash = hash(raw);
    var candidates =
        jdbc.query(
            "select id,user_id,purpose,state='PENDING' and expires_at>clock_timestamp() from identity.tokens where token_hash=?",
            (r, n) ->
                new Token(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getString(3),
                    r.getBoolean(4)),
            hash);
    if (candidates.isEmpty()) throw invalid();
    Token candidate = candidates.getFirst();
    if (!candidate.usable() || !candidate.purpose().equals(purpose)) throw invalid();
    String newHash = encoder.encode(password);
    tx.executeWithoutResult(
        s -> {
          Account account = lock(candidate.user());
          var tokens =
              jdbc.query(
                  "select id,user_id,purpose,state='PENDING' and expires_at>clock_timestamp() from identity.tokens where id=? for update",
                  (r, n) ->
                      new Token(
                          r.getObject(1, UUID.class),
                          r.getObject(2, UUID.class),
                          r.getString(3),
                          r.getBoolean(4)),
                  candidate.id());
          if (tokens.isEmpty()
              || !tokens.getFirst().usable()
              || !tokens.getFirst().purpose().equals(purpose)
              || (purpose.equals("RESET") && !account.verified())
              || (purpose.equals("VERIFICATION") && account.verified())) throw invalid();
          jdbc.update(
              "update identity.tokens set state='CONSUMED',consumed_at=clock_timestamp() where id=?",
              candidate.id());
          jdbc.update(
              "update identity.users set password_hash=?,email_verified=true,must_reset_password=false,security_version=security_version+1,updated_at=clock_timestamp() where id=?",
              newHash,
              account.id());
          jdbc.update(
              "update identity.auth_sessions set revoked_at=coalesce(revoked_at,clock_timestamp()) where user_id=?",
              account.id());
          cancelTokens(account.id());
          emails.cancel(candidate.id());
          jdbc.update(
              "insert into identity.security_events(id,actor_user_id,action) values (?,?,?)",
              UUID.randomUUID(),
              account.id(),
              purpose.equals("RESET") ? "PASSWORD_RESET" : "EMAIL_VERIFIED");
        });
  }

  private Account lock(UUID user) {
    return jdbc.queryForObject(
        "select id,email,email_verified from identity.users where id=? for update",
        (r, n) -> new Account(r.getObject(1, UUID.class), r.getString(2), r.getBoolean(3)),
        user);
  }

  private void issue(Account account, String purpose) {
    var old =
        jdbc.query(
            "select id from identity.tokens where user_id=? and purpose=? and state='PENDING'",
            (r, n) -> r.getObject(1, UUID.class),
            account.id(),
            purpose);
    for (UUID id : old) {
      jdbc.update(
          "update identity.tokens set state=case when expires_at<=clock_timestamp() then 'EXPIRED' else 'REVOKED' end where id=?",
          id);
      emails.cancel(id);
    }
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    UUID id = UUID.randomUUID(), generation = UUID.randomUUID();
    Instant expiry =
        clock
            .instant()
            .plus(purpose.equals("RESET") ? Duration.ofMinutes(30) : Duration.ofHours(24));
    jdbc.update(
        "insert into identity.tokens(id,user_id,purpose,token_hash,generation,expires_at) values (?,?,?,?,?,?)",
        id,
        account.id(),
        purpose,
        hash(raw),
        generation,
        java.sql.Timestamp.from(expiry));
    emails.enqueue(
        id,
        generation,
        expiry,
        account.email(),
        purpose.equals("RESET") ? "Reset your password" : "Verify your email",
        origin + (purpose.equals("RESET") ? "/reset-password" : "/verify-email") + "#token=" + raw);
  }

  private void cancelTokens(UUID user) {
    var ids =
        jdbc.query(
            "select id from identity.tokens where user_id=? and state='PENDING'",
            (r, n) -> r.getObject(1, UUID.class),
            user);
    for (UUID id : ids) {
      jdbc.update("update identity.tokens set state='REVOKED' where id=?", id);
      emails.cancel(id);
    }
  }

  public static byte[] hash(String raw) {
    if (raw == null || raw.length() > 128) throw invalid();
    try {
      return MessageDigest.getInstance("SHA-256")
          .digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable");
    }
  }

  private static ApiFailure invalid() {
    return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_OR_EXPIRED_TOKEN");
  }
}
