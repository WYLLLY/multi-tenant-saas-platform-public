package com.acme.saas.audit;

import java.util.*;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
public class AuditService {
  public record AuditEventView(
      UUID id,
      String action,
      UUID actorUserId,
      UUID targetId,
      java.time.Instant createdAt,
      Map<String, Object> metadata) {}

  private final JdbcTemplate jdbc;
  private final JsonMapper json;

  public AuditService(JdbcTemplate jdbc, JsonMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  public void record(UUID org, UUID actor, String action, UUID target) {
    record(org, actor, action, target, Map.of());
  }

  /** Callers supply selected server facts only: never bodies, titles, credentials or tokens. */
  public void record(UUID org, UUID actor, String action, UUID target, Map<String, ?> metadata) {
    if (!TransactionSynchronizationManager.isActualTransactionActive())
      throw new IllegalStateException("Audit requires a business transaction");
    jdbc.update(
        "insert into app.audit_events(id,organization_id,actor_user_id,action,target_id,request_id,metadata) values (?,?,?,?,?,?,?::jsonb)",
        UUID.randomUUID(),
        org,
        actor,
        action,
        target,
        MDC.get("requestId"),
        json.writeValueAsString(metadata));
  }

  public List<AuditEventView> list(UUID org, long offset, int size) {
    return jdbc.query(
        "select id,action,actor_user_id,target_id,created_at,metadata from app.audit_events where organization_id=? order by created_at desc,id desc limit ? offset ?",
        (r, n) ->
            new AuditEventView(
                r.getObject(1, UUID.class),
                r.getString(2),
                r.getObject(3, UUID.class),
                r.getObject(4, UUID.class),
                r.getTimestamp(5).toInstant(),
                json.readValue(r.getString(6), new TypeReference<Map<String, Object>>() {})),
        org,
        size,
        offset);
  }
}
