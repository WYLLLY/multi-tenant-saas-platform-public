package com.acme.saas.dashboard;

import com.acme.saas.organizations.OrganizationService;
import java.time.*;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class DashboardService {
  public record DashboardView(
      long activeProjects,
      long todo,
      long inProgress,
      long done,
      long assignedToMe,
      long overdue) {}

  private final OrganizationService organizations;
  private final JdbcTemplate jdbc;
  private final Clock clock;

  public DashboardService(OrganizationService organizations, JdbcTemplate jdbc, Clock clock) {
    this.organizations = organizations;
    this.jdbc = jdbc;
    this.clock = clock;
  }

  public DashboardView get(UUID actor, UUID org) {
    return organizations.read(
        actor,
        org,
        access ->
            jdbc.queryForObject(
                """
   with visible_projects as (
     select p.id from app.projects p where p.organization_id=? and not p.archived
       and (? or exists(select 1 from app.project_members m where m.organization_id=p.organization_id and m.project_id=p.id and m.user_id=?))
   ), visible_tasks as (
     select t.status,t.assignee_user_id,t.due_date from app.tasks t
       join visible_projects p on p.id=t.project_id where t.organization_id=? and not t.archived
   )
   select (select count(*) from visible_projects),
     count(*) filter(where status='TODO'),count(*) filter(where status='IN_PROGRESS'),count(*) filter(where status='DONE'),
     count(*) filter(where assignee_user_id=?),count(*) filter(where status<>'DONE' and due_date<?)
   from visible_tasks
   """,
                (r, n) ->
                    new DashboardView(
                        r.getLong(1),
                        r.getLong(2),
                        r.getLong(3),
                        r.getLong(4),
                        r.getLong(5),
                        r.getLong(6)),
                org,
                access.administrator(),
                actor,
                org,
                actor,
                java.sql.Date.valueOf(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC))));
  }
}
