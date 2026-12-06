package com.acme.saas.tasks;

import com.acme.saas.audit.AuditService;
import com.acme.saas.organizations.OrganizationService;
import com.acme.saas.platform.query.QueryOptions;
import com.acme.saas.platform.web.*;
import com.acme.saas.projects.ProjectService;
import com.acme.saas.tasks.internal.*;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class TaskService {
  public record TaskView(
      UUID id,
      UUID organizationId,
      UUID projectId,
      String title,
      String description,
      TaskStatus status,
      TaskPriority priority,
      LocalDate dueDate,
      UUID assigneeUserId,
      boolean archived,
      long version,
      Instant createdAt,
      Instant updatedAt) {}

  private final ProjectService projects;
  private final TaskRepository repository;
  private final JdbcTemplate jdbc;
  private final AuditService audit;
  private final Clock clock;

  public TaskService(
      ProjectService projects,
      TaskRepository repository,
      JdbcTemplate jdbc,
      AuditService audit,
      Clock clock) {
    this.projects = projects;
    this.repository = repository;
    this.jdbc = jdbc;
    this.audit = audit;
    this.clock = clock;
  }

  public TaskView create(UUID actor, UUID org, UUID project, TaskCreate input) {
    return projects.inProject(
        actor,
        org,
        project,
        scope -> {
          scope.requireActive();
          assignee(scope, input.assigneeUserId());
          var task =
              new Task(
                  UUID.randomUUID(),
                  org,
                  project,
                  input.title().strip(),
                  input.description() == null ? "" : input.description(),
                  input.status() == null ? TaskStatus.TODO : input.status(),
                  input.priority() == null ? TaskPriority.MEDIUM : input.priority(),
                  input.dueDate(),
                  input.assigneeUserId(),
                  clock.instant());
          repository.create(task);
          audit.record(org, actor, "TASK_CREATED", task.id());
          return view(task);
        });
  }

  public TaskView get(UUID actor, UUID org, UUID project, UUID id) {
    return projects.inProject(actor, org, project, scope -> view(found(scope, id)));
  }

  public TaskView edit(UUID actor, UUID org, UUID project, UUID id, TaskPatch patch) {
    return projects.inProject(
        actor,
        org,
        project,
        scope -> {
          var task = found(scope, id);
          scope.requireActive();
          active(task);
          OrganizationService.version(task.version(), patch.expectedVersion());
          if (!patch.hasChanges() || (patch.title() != null && patch.title().isBlank()))
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_TASK");
          if (patch.hasAssignee()) assignee(scope, patch.assigneeUserId());
          task.edit(
              patch.title() == null ? task.title() : patch.title().strip(),
              patch.description() == null ? task.description() : patch.description(),
              patch.status() == null ? task.status() : patch.status(),
              patch.priority() == null ? task.priority() : patch.priority(),
              patch.hasDueDate() ? patch.dueDate() : task.dueDate(),
              patch.hasAssignee() ? patch.assigneeUserId() : task.assigneeUserId(),
              clock.instant());
          repository.flush();
          audit.record(org, actor, "TASK_UPDATED", id);
          return view(task);
        });
  }

  public TaskView archive(
      UUID actor, UUID org, UUID project, UUID id, long expected, boolean archived) {
    return projects.inProject(
        actor,
        org,
        project,
        scope -> {
          var task = found(scope, id);
          scope.requireActive();
          OrganizationService.version(task.version(), expected);
          if (task.archived() == archived)
            throw new ApiFailure(HttpStatus.CONFLICT, "TASK_STATE_CONFLICT");
          task.archive(archived, clock.instant());
          repository.flush();
          audit.record(org, actor, archived ? "TASK_ARCHIVED" : "TASK_RESTORED", id);
          return view(task);
        });
  }

  public Page<TaskView> list(
      UUID actor,
      UUID org,
      UUID project,
      boolean includeArchived,
      TaskStatus status,
      TaskPriority priority,
      boolean assignedToMe,
      LocalDate dueBefore,
      String query,
      String sort,
      String direction,
      int page,
      int size) {
    String
        order =
            QueryOptions.order(
                Map.of(
                    "title",
                    "t.title",
                    "createdAt",
                    "t.created_at",
                    "updatedAt",
                    "t.updated_at",
                    "dueDate",
                    "t.due_date",
                    "status",
                    "case t.status when 'TODO' then 1 when 'IN_PROGRESS' then 2 else 3 end",
                    "priority",
                    "case t.priority when 'LOW' then 1 when 'MEDIUM' then 2 else 3 end"),
                sort,
                direction),
        pattern = QueryOptions.pattern(query);
    long offset = QueryOptions.offset(page, size);
    return projects.inProject(
        actor,
        org,
        project,
        scope ->
            Page.of(
                jdbc.query(
                    """
     select t.id,t.organization_id,t.project_id,t.title,t.description,t.status,t.priority,t.due_date,t.assignee_user_id,t.archived,t.version,t.created_at,t.updated_at
     from app.tasks t where t.organization_id=? and t.project_id=? and (? or not t.archived)
       and (? or t.status=?) and (? or t.priority=?) and (? or t.assignee_user_id=?)
       and (? or t.due_date<?) and (t.title ilike ? or t.description ilike ?)
     """
                        + " order by "
                        + order
                        + ",t.id asc limit ? offset ?",
                    (r, n) ->
                        new TaskView(
                            r.getObject(1, UUID.class),
                            r.getObject(2, UUID.class),
                            r.getObject(3, UUID.class),
                            r.getString(4),
                            r.getString(5),
                            TaskStatus.valueOf(r.getString(6)),
                            TaskPriority.valueOf(r.getString(7)),
                            r.getObject(8, LocalDate.class),
                            r.getObject(9, UUID.class),
                            r.getBoolean(10),
                            r.getLong(11),
                            r.getTimestamp(12).toInstant(),
                            r.getTimestamp(13).toInstant()),
                    org,
                    project,
                    includeArchived,
                    status == null,
                    status == null ? "" : status.name(),
                    priority == null,
                    priority == null ? "" : priority.name(),
                    !assignedToMe,
                    actor,
                    dueBefore == null,
                    java.sql.Date.valueOf(dueBefore == null ? LocalDate.of(1970, 1, 1) : dueBefore),
                    pattern,
                    pattern,
                    size + 1,
                    offset),
                page,
                size));
  }

  private Task found(ProjectService.ProjectScope scope, UUID id) {
    var task = repository.find(scope.organization(), scope.project(), id);
    if (task == null) throw OrganizationService.missing();
    return task;
  }

  private void assignee(ProjectService.ProjectScope scope, UUID user) {
    if (user != null
        && !Boolean.TRUE.equals(
            jdbc.queryForObject(
                "select exists(select 1 from app.project_members where organization_id=? and project_id=? and user_id=?)",
                Boolean.class,
                scope.organization(),
                scope.project(),
                user))) throw new ApiFailure(HttpStatus.BAD_REQUEST, "INVALID_ASSIGNEE");
  }

  private static void active(Task task) {
    if (task.archived()) throw new ApiFailure(HttpStatus.CONFLICT, "TASK_ARCHIVED");
  }

  private static TaskView view(Task task) {
    return new TaskView(
        task.id(),
        task.organizationId(),
        task.projectId(),
        task.title(),
        task.description(),
        task.status(),
        task.priority(),
        task.dueDate(),
        task.assigneeUserId(),
        task.archived(),
        task.version(),
        task.createdAt(),
        task.updatedAt());
  }
}
