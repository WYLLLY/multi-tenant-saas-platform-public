package com.acme.saas.identity;

import com.acme.saas.mail.EmailService;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class IdentityMaintenance {
  private record OldToken(UUID id, UUID user) {}

  private final JdbcTemplate jdbc;
  private final TransactionTemplate tx;
  private final EmailService emails;
  private final boolean enabled;

  public IdentityMaintenance(
      JdbcTemplate jdbc,
      PlatformTransactionManager manager,
      EmailService emails,
      @Value("${app.maintenance.enabled:true}") boolean enabled) {
    this.jdbc = jdbc;
    this.tx = new TransactionTemplate(manager);
    this.emails = emails;
    this.enabled = enabled;
    tx.setTimeout(10);
  }

  @Scheduled(fixedDelayString = "${app.maintenance.interval-ms:60000}")
  public void scheduled() {
    if (enabled)
      try {
        cleanBatch();
      } catch (org.springframework.dao.DataAccessException failure) {
        org.slf4j.LoggerFactory.getLogger(IdentityMaintenance.class)
            .warn("identity.cleanup database unavailable");
      }
  }

  public int cleanBatch() {
    int removed =
        tx.execute(
            status ->
                jdbc.update(
                    "delete from identity.rate_limit_buckets where (bucket_key,window_start) in (select bucket_key,window_start from identity.rate_limit_buckets where expires_at<clock_timestamp() order by expires_at,bucket_key limit 500)"));
    removed +=
        tx.execute(
            status ->
                jdbc.update(
                    "delete from identity.auth_sessions where id in (select id from identity.auth_sessions where expires_at<clock_timestamp()-interval '7 days' or revoked_at<clock_timestamp()-interval '7 days' order by expires_at,id limit 500)"));
    var tokens =
        jdbc.query(
            "select id,user_id from identity.tokens where expires_at<clock_timestamp()-interval '7 days' order by expires_at,id limit 500",
            (r, n) -> new OldToken(r.getObject(1, UUID.class), r.getObject(2, UUID.class)));
    for (OldToken token : tokens)
      removed +=
          tx.execute(
              status -> {
                var users =
                    jdbc.query(
                        "select id from identity.users where id=? for update skip locked",
                        (r, n) -> r.getObject(1, UUID.class),
                        token.user());
                if (users.isEmpty()) return 0;
                emails.cancel(token.id());
                return jdbc.update(
                    "delete from identity.tokens where id=? and user_id=? and expires_at<clock_timestamp()-interval '7 days'",
                    token.id(),
                    token.user());
              });
    return removed;
  }
}
