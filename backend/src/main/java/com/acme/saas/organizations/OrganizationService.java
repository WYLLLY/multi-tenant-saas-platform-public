package com.acme.saas.organizations;

import com.acme.saas.audit.AuditService;
import com.acme.saas.mail.EmailService;
import com.acme.saas.organizations.internal.*;
import com.acme.saas.platform.tenant.TenantTransactionExecutor;
import com.acme.saas.platform.web.*;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class OrganizationService {
  public enum Role {
    OWNER,
    ADMIN,
    MEMBER
  }

  public record Access(UUID actor, UUID organization, Role role, UUID owner, long version) {
    public boolean administrator() {
      return role != Role.MEMBER;
    }

    public void requireAdmin() {
      if (!administrator()) throw forbidden();
    }

    public void requireOwner() {
      if (role != Role.OWNER) throw forbidden();
    }
  }

  public record OrganizationView(UUID id, String name, UUID ownerUserId, long version, Role role) {}

  public record MemberView(UUID userId, String email, String displayName, Role role) {}

  private final TenantTransactionExecutor tenants;
  private final OrganizationRepository repository;
  private final JdbcTemplate jdbc;
  private final AuditService audit;
  private final Clock clock;
  private final EmailService emails;

  public OrganizationService(
      TenantTransactionExecutor tenants,
      OrganizationRepository repository,
      JdbcTemplate jdbc,
      AuditService audit,
      Clock clock,
      EmailService emails) {
    this.tenants = tenants;
    this.repository = repository;
    this.jdbc = jdbc;
    this.audit = audit;
    this.clock = clock;
    this.emails = emails;
  }

  public OrganizationView create(UUID actor, String name) {
    UUID org = UUID.randomUUID();
    return tenants.execute(
        actor,
        org,
        () -> {
          if (!Boolean.TRUE.equals(
              jdbc.queryForObject(
                  "select email_verified and not must_reset_password from identity.users where id=?",
                  Boolean.class,
                  actor))) throw forbidden();
          var entity = new Organization(org, name.strip(), actor, clock.instant());
          repository.create(entity);
          jdbc.update(
              "insert into app.memberships(organization_id,user_id,base_role) values (?,?,'ADMIN')",
              org,
              actor);
          audit.record(org, actor, "ORGANIZATION_CREATED", org);
          return view(entity, Role.OWNER);
        });
  }

  public Page<OrganizationView> discover(UUID actor, int page, int size) {
    return tenants.discover(
        actor,
        () ->
            Page.of(
                jdbc.query(
                    """
   select o.id,o.name,o.owner_user_id,o.version,case when o.owner_user_id=? then 'OWNER' else m.base_role end
   from app.organizations o join app.memberships m on m.organization_id=o.id and m.user_id=?
   order by o.name,o.id limit ? offset ?
   """,
                    (r, n) ->
                        new OrganizationView(
                            r.getObject(1, UUID.class),
                            r.getString(2),
                            r.getObject(3, UUID.class),
                            r.getLong(4),
                            Role.valueOf(r.getString(5))),
                    actor,
                    actor,
                    size + 1,
                    (long) page * size),
                page,
                size));
  }

  public OrganizationView get(UUID actor, UUID org) {
    return read(actor, org, access -> view(repository.get(org), access.role()));
  }

  public OrganizationView rename(UUID actor, UUID org, String name, long expected) {
    return write(
        actor,
        org,
        access -> {
          access.requireAdmin();
          var entity = repository.get(org);
          version(entity.version(), expected);
          entity.rename(name.strip(), clock.instant());
          repository.flush();
          audit.record(org, actor, "ORGANIZATION_RENAMED", org);
          return view(entity, access.role());
        });
  }

  public Page<MemberView> members(UUID actor, UUID org, int page, int size) {
    return read(
        actor,
        org,
        access -> {
          access.requireAdmin();
          return Page.of(
              jdbc.query(
                  """
   select m.user_id,u.email,u.display_name,case when m.user_id=? then 'OWNER' else m.base_role end
   from app.memberships m join identity.users u on u.id=m.user_id where m.organization_id=? order by u.display_name,m.user_id limit ? offset ?
   """,
                  (r, n) ->
                      new MemberView(
                          r.getObject(1, UUID.class),
                          r.getString(2),
                          r.getString(3),
                          Role.valueOf(r.getString(4))),
                  access.owner(),
                  org,
                  size + 1,
                  (long) page * size),
              page,
              size);
        });
  }

  public Page<AuditService.AuditEventView> events(UUID actor, UUID org, int page, int size) {
    return read(
        actor,
        org,
        access -> {
          access.requireAdmin();
          return Page.of(audit.list(org, (long) page * size, size + 1), page, size);
        });
  }

  public void role(UUID actor, UUID org, UUID target, String role) {
    write(
        actor,
        org,
        access -> {
          access.requireOwner();
          if (target.equals(access.owner()))
            throw new ApiFailure(HttpStatus.CONFLICT, "OWNER_ROLE_DERIVED");
          if (!memberExists(org, target)) throw missing();
          jdbc.update(
              "update app.memberships set base_role=? where organization_id=? and user_id=?",
              role,
              org,
              target);
          audit.record(org, actor, "MEMBER_ROLE_CHANGED", target);
          return null;
        });
  }

  public void remove(UUID actor, UUID org, UUID target) {
    write(
        actor,
        org,
        access -> {
          access.requireAdmin();
          if (target.equals(access.owner()))
            throw new ApiFailure(HttpStatus.CONFLICT, "OWNER_MUST_TRANSFER");
          var roles =
              jdbc.query(
                  "select base_role from app.memberships where organization_id=? and user_id=?",
                  (r, n) -> r.getString(1),
                  org,
                  target);
          if (roles.isEmpty()) throw missing();
          if (access.role() != Role.OWNER && roles.getFirst().equals("ADMIN")) throw forbidden();
          Map<String, Object> cleanup = revokeAccess(org, target);
          jdbc.update(
              "delete from app.memberships where organization_id=? and user_id=?", org, target);
          audit.record(org, actor, "MEMBER_REMOVED", target, cleanup);
          return null;
        });
  }

  public void leave(UUID actor, UUID org) {
    write(
        actor,
        org,
        access -> {
          if (access.role() == Role.OWNER)
            throw new ApiFailure(HttpStatus.CONFLICT, "OWNER_MUST_TRANSFER");
          Map<String, Object> cleanup = revokeAccess(org, actor);
          jdbc.update(
              "delete from app.memberships where organization_id=? and user_id=?", org, actor);
          audit.record(org, actor, "MEMBER_LEFT", actor, cleanup);
          return null;
        });
  }

  public OrganizationView transfer(UUID actor, UUID org, UUID target, long expected) {
    return write(
        actor,
        org,
        access -> {
          access.requireOwner();
          var entity = repository.get(org);
          version(entity.version(), expected);
          if (target.equals(actor)) throw new ApiFailure(HttpStatus.CONFLICT, "ALREADY_OWNER");
          if (!memberExists(org, target)) throw missing();
          jdbc.update(
              "update app.memberships set base_role='ADMIN' where organization_id=? and user_id in (?,?)",
              org,
              actor,
              target);
          entity.transfer(target, clock.instant());
          repository.flush();
          audit.record(org, actor, "OWNERSHIP_TRANSFERRED", target);
          return view(entity, Role.ADMIN);
        });
  }

  public <T> T read(UUID actor, UUID org, Function<Access, T> work) {
    return locked(actor, org, false, work);
  }

  public <T> T write(UUID actor, UUID org, Function<Access, T> work) {
    return locked(actor, org, true, work);
  }

  private <T> T locked(UUID actor, UUID org, boolean exclusive, Function<Access, T> work) {
    return tenants.execute(
        actor,
        org,
        () -> {
          if (!memberExists(org, actor)) throw missing();
          var rows =
              jdbc.query(
                  "select o.id from app.organizations o where o.id=? for "
                      + (exclusive ? "update" : "share")
                      + " of o",
                  (r, n) -> r.getObject(1, UUID.class),
                  org);
          if (rows.isEmpty()) throw missing();
          var roles =
              jdbc.query(
                  "select base_role from app.memberships where organization_id=? and user_id=?",
                  (r, n) -> r.getString(1),
                  org,
                  actor);
          if (roles.isEmpty()) throw missing();
          var entity = repository.get(org);
          Role role = entity.owner().equals(actor) ? Role.OWNER : Role.valueOf(roles.getFirst());
          return work.apply(new Access(actor, org, role, entity.owner(), entity.version()));
        });
  }

  private boolean memberExists(UUID org, UUID user) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select exists(select 1 from app.memberships where organization_id=? and user_id=?)",
            Boolean.class,
            org,
            user));
  }

  private static OrganizationView view(Organization entity, Role role) {
    return new OrganizationView(entity.id(), entity.name(), entity.owner(), entity.version(), role);
  }

  public static void version(long actual, long expected) {
    if (actual != expected) throw new ApiFailure(HttpStatus.CONFLICT, "VERSION_CONFLICT");
  }

  public static ApiFailure missing() {
    return new ApiFailure(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND");
  }

  public static ApiFailure forbidden() {
    return new ApiFailure(HttpStatus.FORBIDDEN, "ACTION_FORBIDDEN");
  }

  private Map<String, Object> revokeAccess(UUID org, UUID user) {
    var projectIds =
        jdbc.query(
            """
      select p.id from app.projects p where p.organization_id=? and exists(
        select 1 from app.project_members m where m.organization_id=p.organization_id and m.project_id=p.id and m.user_id=?)
      order by p.id for update of p
      """,
            (r, n) -> r.getObject(1, UUID.class),
            org,
            user);
    int affectedTasks = 0;
    for (UUID project : projectIds) {
      affectedTasks +=
          jdbc.update(
              "update app.tasks set assignee_user_id=null,version=version+1,updated_at=? where organization_id=? and project_id=? and assignee_user_id=?",
              java.sql.Timestamp.from(clock.instant()),
              org,
              project,
              user);
      jdbc.update(
          "delete from app.project_members where organization_id=? and project_id=? and user_id=?",
          org,
          project,
          user);
    }
    // An old invitation is an outstanding grant: removal/leave must not allow it to re-create
    // access.
    var invitations =
        jdbc.query(
            "select i.id from app.invitations i join identity.users u on u.id=? and u.email=i.email where i.organization_id=? and i.state='PENDING' order by i.id",
            (r, n) -> r.getObject(1, UUID.class),
            user,
            org);
    for (UUID invitation : invitations) {
      jdbc.update(
          "update app.invitations set state='REVOKED' where organization_id=? and id=?",
          org,
          invitation);
      emails.cancel(invitation);
    }
    return Map.of(
        "projectsRemoved",
        projectIds.size(),
        "affectedTasks",
        affectedTasks,
        "invitationsRevoked",
        invitations.size());
  }
}
