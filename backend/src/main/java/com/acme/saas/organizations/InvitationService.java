package com.acme.saas.organizations;

import com.acme.saas.audit.AuditService;
import com.acme.saas.identity.AccountService;
import com.acme.saas.identity.IdentityService;
import com.acme.saas.mail.EmailService;
import com.acme.saas.platform.tenant.TenantTransactionExecutor;
import com.acme.saas.platform.web.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class InvitationService {
  public record InvitationView(
      UUID id, String email, String role, String state, Instant expiresAt, String deliveryState) {}

  public record Accepted(UUID organizationId) {}

  private record Candidate(UUID id, UUID org) {}

  private final OrganizationService organizations;
  private final TenantTransactionExecutor tenants;
  private final JdbcTemplate jdbc;
  private final EmailService emails;
  private final AuditService audit;
  private final Clock clock;
  private final String origin;
  private final SecureRandom random = new SecureRandom();

  public InvitationService(
      OrganizationService organizations,
      TenantTransactionExecutor tenants,
      JdbcTemplate jdbc,
      EmailService emails,
      AuditService audit,
      Clock clock,
      @Value("${app.public-origin}") String origin) {
    this.organizations = organizations;
    this.tenants = tenants;
    this.jdbc = jdbc;
    this.emails = emails;
    this.audit = audit;
    this.clock = clock;
    this.origin = origin.replaceAll("/$", "");
  }

  public void authorizeCreate(UUID actor, UUID org, String role) {
    organizations.read(
        actor,
        org,
        access -> {
          allowed(access, role);
          return null;
        });
  }

  public InvitationView create(UUID actor, UUID org, String email, String role) {
    return organizations.write(
        actor,
        org,
        access -> {
          allowed(access, role);
          String normalized = IdentityService.normalize(email);
          var expired =
              jdbc.query(
                  "select id from app.invitations where organization_id=? and email=? and state='PENDING' and expires_at<=clock_timestamp()",
                  (r, n) -> r.getObject(1, UUID.class),
                  org,
                  normalized);
          for (UUID id : expired) {
            jdbc.update(
                "update app.invitations set state='EXPIRED' where organization_id=? and id=?",
                org,
                id);
            emails.cancel(id);
          }
          if (Boolean.TRUE.equals(
              jdbc.queryForObject(
                  "select exists(select 1 from app.invitations where organization_id=? and email=? and state='PENDING')",
                  Boolean.class,
                  org,
                  normalized))) throw new ApiFailure(HttpStatus.CONFLICT, "INVITATION_PENDING");
          UUID id = UUID.randomUUID(), generation = UUID.randomUUID();
          String raw = token();
          Instant expiry = clock.instant().plus(Duration.ofHours(72));
          jdbc.update(
              "insert into app.invitations(id,organization_id,email,proposed_role,token_hash,generation,created_by,expires_at) values (?,?,?,?,?,?,?,?)",
              id,
              org,
              normalized,
              role,
              AccountService.hash(raw),
              generation,
              actor,
              java.sql.Timestamp.from(expiry));
          enqueue(id, generation, expiry, normalized, raw);
          audit.record(org, actor, "INVITATION_CREATED", id);
          return get(org, id);
        });
  }

  public Page<InvitationView> list(UUID actor, UUID org, int page, int size) {
    return organizations.read(
        actor,
        org,
        access -> {
          access.requireAdmin();
          return Page.of(
              jdbc.query(
                  select()
                      + " where i.organization_id=? order by i.created_at desc,i.id desc limit ? offset ?",
                  (r, n) -> view(r),
                  org,
                  size + 1,
                  (long) page * size),
              page,
              size);
        });
  }

  public String recipient(UUID actor, UUID org, UUID id) {
    return organizations.read(
        actor,
        org,
        access -> {
          var invite = get(org, id);
          allowed(access, invite.role());
          return invite.email();
        });
  }

  public void resend(UUID actor, UUID org, UUID id) {
    organizations.write(
        actor,
        org,
        access -> {
          var invite = get(org, id);
          allowed(access, invite.role());
          if (!Set.of("PENDING", "EXPIRED").contains(invite.state()))
            throw new ApiFailure(HttpStatus.CONFLICT, "INVITATION_CLOSED");
          emails.cancel(id);
          UUID generation = UUID.randomUUID();
          String raw = token();
          Instant expiry = clock.instant().plus(Duration.ofHours(72));
          jdbc.update(
              "update app.invitations set token_hash=?,generation=?,state='PENDING',expires_at=? where organization_id=? and id=?",
              AccountService.hash(raw),
              generation,
              java.sql.Timestamp.from(expiry),
              org,
              id);
          enqueue(id, generation, expiry, invite.email(), raw);
          audit.record(org, actor, "INVITATION_RESENT", id);
          return null;
        });
  }

  public void revoke(UUID actor, UUID org, UUID id) {
    organizations.write(
        actor,
        org,
        access -> {
          var invite = get(org, id);
          allowed(access, invite.role());
          if (!Set.of("PENDING", "EXPIRED").contains(invite.state()))
            throw new ApiFailure(HttpStatus.CONFLICT, "INVITATION_CLOSED");
          jdbc.update(
              "update app.invitations set state='REVOKED' where organization_id=? and id=?",
              org,
              id);
          emails.cancel(id);
          audit.record(org, actor, "INVITATION_REVOKED", id);
          return null;
        });
  }

  public Accepted accept(UUID actor, String raw) {
    byte[] hash = AccountService.hash(raw);
    Candidate candidate =
        tenants.invitationLookup(
            actor,
            hash,
            () -> {
              var rows =
                  jdbc.query(
                      """
       select i.id,i.organization_id from app.invitations i join identity.users u on u.id=? and u.email=i.email
       where i.token_hash=? and i.state='PENDING' and i.expires_at>clock_timestamp() and u.email_verified and not u.must_reset_password
       """,
                      (r, n) ->
                          new Candidate(r.getObject(1, UUID.class), r.getObject(2, UUID.class)),
                      actor,
                      hash);
              if (rows.isEmpty()) throw invalid();
              return rows.getFirst();
            });
    return tenants.execute(
        actor,
        candidate.org(),
        () -> {
          var locked =
              jdbc.query(
                  "select o.id from app.organizations o where o.id=? for update of o",
                  (r, n) -> r.getObject(1, UUID.class),
                  candidate.org());
          if (locked.isEmpty()) throw invalid();
          var roles =
              jdbc.query(
                  """
       select i.proposed_role from app.invitations i join identity.users u on u.id=? and u.email=i.email
       where i.organization_id=? and i.id=? and i.token_hash=? and i.state='PENDING' and i.expires_at>clock_timestamp() and u.email_verified and not u.must_reset_password
       """,
                  (r, n) -> r.getString(1),
                  actor,
                  candidate.org(),
                  candidate.id(),
                  hash);
          if (roles.isEmpty()) throw invalid();
          jdbc.update(
              "insert into app.memberships(organization_id,user_id,base_role) values (?,?,?) on conflict(organization_id,user_id) do nothing",
              candidate.org(),
              actor,
              roles.getFirst());
          jdbc.update(
              "update app.invitations set state='ACCEPTED',accepted_at=clock_timestamp() where organization_id=? and id=?",
              candidate.org(),
              candidate.id());
          emails.cancel(candidate.id());
          audit.record(candidate.org(), actor, "INVITATION_ACCEPTED", candidate.id());
          return new Accepted(candidate.org());
        });
  }

  private static void allowed(OrganizationService.Access access, String role) {
    access.requireAdmin();
    if (role.equals("ADMIN")) access.requireOwner();
  }

  private InvitationView get(UUID org, UUID id) {
    var rows =
        jdbc.query(select() + " where i.organization_id=? and i.id=?", (r, n) -> view(r), org, id);
    if (rows.isEmpty()) throw OrganizationService.missing();
    return rows.getFirst();
  }

  private static String select() {
    return "select i.id,i.email,i.proposed_role,i.state,i.expires_at,coalesce((select e.state from delivery.email_outbox e where e.reference_id=i.id and e.generation=i.generation order by e.created_at desc limit 1),'UNAVAILABLE') from app.invitations i";
  }

  private static InvitationView view(java.sql.ResultSet r) throws java.sql.SQLException {
    return new InvitationView(
        r.getObject(1, UUID.class),
        r.getString(2),
        r.getString(3),
        r.getString(4),
        r.getTimestamp(5).toInstant(),
        r.getString(6));
  }

  private void enqueue(UUID id, UUID generation, Instant expiry, String email, String token) {
    emails.enqueue(
        id, generation, expiry, email, "Join your workspace", origin + "/invite#token=" + token);
  }

  private String token() {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static ApiFailure invalid() {
    return new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_OR_EXPIRED_INVITATION");
  }
}
