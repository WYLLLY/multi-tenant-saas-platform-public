package com.acme.saas.projects;

import com.acme.saas.audit.AuditService;
import com.acme.saas.organizations.OrganizationService;
import com.acme.saas.platform.query.QueryOptions;
import com.acme.saas.platform.web.*;
import com.acme.saas.projects.internal.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ProjectService {
  public record ProjectView(
      UUID id,
      UUID organizationId,
      String name,
      String description,
      boolean archived,
      long version,
      Instant createdAt,
      Instant updatedAt) {}

  public record CollaboratorView(UUID userId, String email, String displayName) {}

  public record ProjectScope(UUID actor, UUID organization, UUID project, boolean archived) {
    public void requireActive() {
      if (archived) throw closed();
    }
  }

  private final OrganizationService organizations;
  private final ProjectRepository repository;
  private final JdbcTemplate jdbc;
  private final AuditService audit;
  private final Clock clock;

  public ProjectService(
      OrganizationService organizations,
      ProjectRepository repository,
      JdbcTemplate jdbc,
      AuditService audit,
      Clock clock) {
    this.organizations = organizations;
    this.repository = repository;
    this.jdbc = jdbc;
    this.audit = audit;
    this.clock = clock;
  }

  public ProjectView create(UUID actor, UUID org, String name, String description) {
    return organizations.write(
        actor,
        org,
        access -> {
          access.requireAdmin();
          var project =
              new Project(
                  UUID.randomUUID(),
                  org,
                  name.strip(),
                  description == null ? "" : description,
                  clock.instant());
          repository.create(project);
          jdbc.update(
              "insert into app.project_members(organization_id,project_id,user_id) values (?,?,?)",
              org,
              project.id(),
              actor);
          audit.record(org, actor, "PROJECT_CREATED", project.id());
          return view(project);
        });
  }

  public ProjectView get(UUID actor, UUID org, UUID project) {
    return organizations.read(actor, org, access -> view(visible(access, project)));
  }

  public Page<ProjectView> list(
      UUID actor,
      UUID org,
      boolean includeArchived,
      String query,
      String sort,
      String direction,
      int page,
      int size) {
    String
        order =
            QueryOptions.order(
                Map.of("name", "p.name", "createdAt", "p.created_at", "updatedAt", "p.updated_at"),
                sort,
                direction),
        pattern = QueryOptions.pattern(query);
    long offset = QueryOptions.offset(page, size);
    return organizations.read(
        actor,
        org,
        access ->
            Page.of(
                jdbc.query(
                    """
     select p.id,p.organization_id,p.name,p.description,p.archived,p.version,p.created_at,p.updated_at from app.projects p
     where p.organization_id=? and (? or not p.archived) and (p.name ilike ? or p.description ilike ?)
       and (? or exists(select 1 from app.project_members m where m.organization_id=p.organization_id and m.project_id=p.id and m.user_id=?))
     """
                        + " order by "
                        + order
                        + ",p.id asc limit ? offset ?",
                    (r, n) ->
                        new ProjectView(
                            r.getObject(1, UUID.class),
                            r.getObject(2, UUID.class),
                            r.getString(3),
                            r.getString(4),
                            r.getBoolean(5),
                            r.getLong(6),
                            r.getTimestamp(7).toInstant(),
                            r.getTimestamp(8).toInstant()),
                    org,
                    includeArchived,
                    pattern,
                    pattern,
                    access.administrator(),
                    actor,
                    size + 1,
                    offset),
                page,
                size));
  }

  public ProjectView edit(
      UUID actor, UUID org, UUID id, String name, String description, long expected) {
    return organizations.write(
        actor,
        org,
        access -> {
          var project = visible(access, id);
          access.requireAdmin();
          active(project);
          OrganizationService.version(project.version(), expected);
          if ((name == null && description == null) || (name != null && name.isBlank()))
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_PROJECT");
          project.edit(name == null ? null : name.strip(), description, clock.instant());
          repository.flush();
          audit.record(org, actor, "PROJECT_UPDATED", id);
          return view(project);
        });
  }

  public ProjectView archive(UUID actor, UUID org, UUID id, long expected, boolean archived) {
    return organizations.write(
        actor,
        org,
        access -> {
          var project = visible(access, id);
          access.requireAdmin();
          OrganizationService.version(project.version(), expected);
          if (project.archived() == archived)
            throw new ApiFailure(HttpStatus.CONFLICT, "PROJECT_STATE_CONFLICT");
          project.archive(archived, clock.instant());
          repository.flush();
          audit.record(org, actor, archived ? "PROJECT_ARCHIVED" : "PROJECT_RESTORED", id);
          return view(project);
        });
  }

  public Page<CollaboratorView> collaborators(UUID actor, UUID org, UUID id, int page, int size) {
    return organizations.read(
        actor,
        org,
        access -> {
          visible(access, id);
          return Page.of(
              jdbc.query(
                  "select m.user_id,u.email,u.display_name from app.project_members m join identity.users u on u.id=m.user_id where m.organization_id=? and m.project_id=? order by u.display_name,m.user_id limit ? offset ?",
                  (r, n) ->
                      new CollaboratorView(
                          r.getObject(1, UUID.class), r.getString(2), r.getString(3)),
                  org,
                  id,
                  size + 1,
                  QueryOptions.offset(page, size)),
              page,
              size);
        });
  }

  public void add(UUID actor, UUID org, UUID id, UUID user) {
    organizations.write(
        actor,
        org,
        access -> {
          var project = visible(access, id);
          access.requireAdmin();
          active(project);
          if (!Boolean.TRUE.equals(
              jdbc.queryForObject(
                  "select exists(select 1 from app.memberships where organization_id=? and user_id=?)",
                  Boolean.class,
                  org,
                  user))) throw OrganizationService.missing();
          int inserted =
              jdbc.update(
                  "insert into app.project_members(organization_id,project_id,user_id) values (?,?,?) on conflict(organization_id,project_id,user_id) do nothing",
                  org,
                  id,
                  user);
          if (inserted == 1) audit.record(org, actor, "COLLABORATOR_ADDED", user);
          return null;
        });
  }

  public void remove(UUID actor, UUID org, UUID id, UUID user) {
    organizations.write(
        actor,
        org,
        access -> {
          visible(access, id);
          access.requireAdmin();
          int affectedTasks =
              jdbc.update(
                  "update app.tasks set assignee_user_id=null,version=version+1,updated_at=? where organization_id=? and project_id=? and assignee_user_id=?",
                  java.sql.Timestamp.from(clock.instant()),
                  org,
                  id,
                  user);
          if (jdbc.update(
                  "delete from app.project_members where organization_id=? and project_id=? and user_id=?",
                  org,
                  id,
                  user)
              == 0) throw OrganizationService.missing();
          audit.record(
              org,
              actor,
              "COLLABORATOR_REMOVED",
              user,
              Map.of("projectId", id.toString(), "affectedTasks", affectedTasks));
          return null;
        });
  }

  /** Shares the organization lock and freshly checked project visibility with task operations. */
  public <T> T inProject(UUID actor, UUID org, UUID project, Function<ProjectScope, T> work) {
    return organizations.read(
        actor,
        org,
        access -> {
          var found = visible(access, project);
          return work.apply(new ProjectScope(actor, org, project, found.archived()));
        });
  }

  private Project visible(OrganizationService.Access access, UUID project) {
    boolean visible =
        Boolean.TRUE.equals(
            jdbc.queryForObject(
                "select exists(select 1 from app.projects p where p.organization_id=? and p.id=? and (? or exists(select 1 from app.project_members m where m.organization_id=p.organization_id and m.project_id=p.id and m.user_id=?)))",
                Boolean.class,
                access.organization(),
                project,
                access.administrator(),
                access.actor()));
    if (!visible) throw OrganizationService.missing();
    return repository.get(access.organization(), project);
  }

  private static ProjectView view(Project p) {
    return new ProjectView(
        p.id(),
        p.organizationId(),
        p.name(),
        p.description(),
        p.archived(),
        p.version(),
        p.createdAt(),
        p.updatedAt());
  }

  private static void active(Project p) {
    if (p.archived()) throw closed();
  }

  private static ApiFailure closed() {
    return new ApiFailure(HttpStatus.CONFLICT, "PROJECT_ARCHIVED");
  }
}
