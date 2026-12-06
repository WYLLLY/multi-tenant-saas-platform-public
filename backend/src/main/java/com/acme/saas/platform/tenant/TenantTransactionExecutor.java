package com.acme.saas.platform.tenant;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transaction-local context; OrganizationService authorizes after acquiring the organization lock.
 */
@Component
public class TenantTransactionExecutor {
  private final JdbcTemplate jdbc;
  private final TransactionTemplate transaction;

  public TenantTransactionExecutor(JdbcTemplate jdbc, PlatformTransactionManager manager) {
    this.jdbc = jdbc;
    this.transaction = new TransactionTemplate(manager);
    this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    this.transaction.setReadOnly(false);
    this.transaction.setTimeout(10);
  }

  public <T> T execute(UUID actorId, UUID organizationId, Supplier<T> work) {
    Objects.requireNonNull(actorId, "actorId");
    Objects.requireNonNull(organizationId, "organizationId");
    return run(actorId, organizationId, work);
  }

  public <T> T discover(UUID actorId, Supplier<T> work) {
    return run(actorId, null, work);
  }

  public <T> T invitationLookup(UUID actorId, byte[] hash, Supplier<T> work) {
    Objects.requireNonNull(hash, "hash");
    if (hash.length != 32) throw new IllegalArgumentException("SHA-256 required");
    return discover(
        actorId,
        () -> {
          jdbc.queryForObject(
              "select set_config('app.invitation_hash',?,true)",
              String.class,
              java.util.HexFormat.of().formatHex(hash));
          return work.get();
        });
  }

  private <T> T run(UUID actorId, UUID organizationId, Supplier<T> work) {
    Objects.requireNonNull(actorId, "actorId");
    Objects.requireNonNull(work, "work");
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Tenant transaction must be the outer transaction");
    }
    return transaction.execute(
        status -> {
          jdbc.queryForObject(
              "select set_config('app.actor_user_id', ?, true)", String.class, actorId.toString());
          jdbc.queryForObject(
              "select set_config('app.organization_id', ?, true)",
              String.class,
              organizationId == null ? "" : organizationId.toString());
          jdbc.queryForObject("select set_config('app.invitation_hash','',true)", String.class);
          jdbc.execute("set local lock_timeout='2s'");
          jdbc.execute("set local statement_timeout='10s'");
          return work.get();
        });
  }
}
