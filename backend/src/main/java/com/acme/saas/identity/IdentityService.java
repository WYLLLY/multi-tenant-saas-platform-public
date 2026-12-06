package com.acme.saas.identity;

import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class IdentityService {
  public record UserView(UUID id, String email, String displayName) {}

  private record Credentials(
      UUID id, String hash, long version, boolean verified, boolean resetRequired) {}

  private final JdbcTemplate jdbc;
  private final PasswordEncoder encoder;
  private final TransactionTemplate tx;
  private final String dummyHash;

  public IdentityService(
      JdbcTemplate jdbc, PasswordEncoder encoder, PlatformTransactionManager manager) {
    this.jdbc = jdbc;
    this.encoder = encoder;
    this.tx = new TransactionTemplate(manager);
    this.dummyHash = encoder.encode(UUID.randomUUID().toString());
  }

  public static String normalize(String email) {
    return email.trim().toLowerCase(Locale.ROOT);
  }

  public AuthenticatedUser authenticate(String email, String password) {
    if (email == null || email.length() > 254 || password == null || password.length() > 128)
      throw invalid();
    var snapshots =
        jdbc.query(
            "select id,password_hash,security_version,email_verified,must_reset_password from identity.users where email=?",
            (r, n) ->
                new Credentials(
                    r.getObject(1, UUID.class),
                    r.getString(2),
                    r.getLong(3),
                    r.getBoolean(4),
                    r.getBoolean(5)),
            normalize(email));
    Credentials verified = snapshots.isEmpty() ? null : snapshots.getFirst();
    boolean matches = encoder.matches(password, verified == null ? dummyHash : verified.hash());
    if (verified == null || !matches) throw invalid();
    return tx.execute(
        status -> {
          var current =
              jdbc.query(
                  "select id,password_hash,security_version,email_verified,must_reset_password from identity.users where id=? for update",
                  (r, n) ->
                      new Credentials(
                          r.getObject(1, UUID.class),
                          r.getString(2),
                          r.getLong(3),
                          r.getBoolean(4),
                          r.getBoolean(5)),
                  verified.id());
          if (current.isEmpty()) throw invalid();
          Credentials fresh = current.getFirst();
          if (!fresh.hash().equals(verified.hash())
              || fresh.version() != verified.version()
              || !fresh.verified()
              || fresh.resetRequired()) throw invalid();
          UUID id = UUID.randomUUID();
          jdbc.update(
              "insert into identity.auth_sessions(id,user_id,security_version) values (?,?,?)",
              id,
              fresh.id(),
              fresh.version());
          event(fresh.id(), "LOGIN_SUCCEEDED");
          return new AuthenticatedUser(fresh.id(), id, fresh.version());
        });
  }

  public boolean validate(AuthenticatedUser principal) {
    return Boolean.TRUE.equals(
        tx.execute(
            status -> {
              var users =
                  jdbc.query(
                      "select security_version,email_verified,must_reset_password from identity.users where id=? for share",
                      (r, n) ->
                          r.getLong(1) == principal.securityVersion()
                              && r.getBoolean(2)
                              && !r.getBoolean(3),
                      principal.userId());
              if (users.isEmpty() || !users.getFirst()) return false;
              return jdbc.update(
                      """
        update identity.auth_sessions set last_seen_at=clock_timestamp()
        where id=? and user_id=? and security_version=? and revoked_at is null
          and expires_at>clock_timestamp() and last_seen_at>clock_timestamp()-interval '30 minutes'
        """,
                      principal.authSessionId(),
                      principal.userId(),
                      principal.securityVersion())
                  == 1;
            }));
  }

  public UserView user(UUID id) {
    return jdbc.queryForObject(
        "select id,email,display_name from identity.users where id=?",
        (r, n) -> new UserView(r.getObject(1, UUID.class), r.getString(2), r.getString(3)),
        id);
  }

  public void logout(AuthenticatedUser user) {
    tx.executeWithoutResult(
        status -> {
          lock(user.userId());
          jdbc.update(
              "update identity.auth_sessions set revoked_at=coalesce(revoked_at,clock_timestamp()) where id=? and user_id=?",
              user.authSessionId(),
              user.userId());
          event(user.userId(), "LOGOUT");
        });
  }

  public void logoutAll(AuthenticatedUser user) {
    tx.executeWithoutResult(
        status -> {
          lock(user.userId());
          jdbc.update(
              "update identity.users set security_version=security_version+1,updated_at=clock_timestamp() where id=?",
              user.userId());
          jdbc.update(
              "update identity.auth_sessions set revoked_at=coalesce(revoked_at,clock_timestamp()) where user_id=?",
              user.userId());
          event(user.userId(), "LOGOUT_ALL");
        });
  }

  private void lock(UUID user) {
    jdbc.queryForObject("select id from identity.users where id=? for update", UUID.class, user);
  }

  private void event(UUID user, String action) {
    jdbc.update(
        "insert into identity.security_events(id,actor_user_id,action) values (?,?,?)",
        UUID.randomUUID(),
        user,
        action);
  }

  private static BadCredentialsException invalid() {
    return new BadCredentialsException("Invalid credentials");
  }
}
