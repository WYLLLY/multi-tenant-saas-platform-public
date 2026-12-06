CREATE TABLE app.tasks (
 id uuid PRIMARY KEY NOT DEFERRABLE,
 organization_id uuid NOT NULL,
 project_id uuid NOT NULL,
 title varchar(200) NOT NULL CHECK(length(btrim(title))>0),
 description text NOT NULL DEFAULT '' CHECK(length(description)<=10000),
 status varchar(16) NOT NULL DEFAULT 'TODO' CHECK(status IN ('TODO','IN_PROGRESS','DONE')),
 priority varchar(6) NOT NULL DEFAULT 'MEDIUM' CHECK(priority IN ('LOW','MEDIUM','HIGH')),
 due_date date,
 assignee_user_id uuid,
 archived boolean NOT NULL DEFAULT false,
 version bigint NOT NULL DEFAULT 0 CHECK(version>=0),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 CONSTRAINT fk_task_project FOREIGN KEY(organization_id,project_id) REFERENCES app.projects(organization_id,id) ON DELETE NO ACTION ON UPDATE NO ACTION,
 CONSTRAINT fk_task_assignee FOREIGN KEY(organization_id,project_id,assignee_user_id) REFERENCES app.project_members(organization_id,project_id,user_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);
CREATE INDEX tasks_project_list ON app.tasks(organization_id,project_id,archived,status,created_at,id);
CREATE INDEX tasks_assignee ON app.tasks(organization_id,assignee_user_id,project_id) WHERE assignee_user_id IS NOT NULL;
GRANT SELECT ON app.tasks TO app_web;
GRANT INSERT(id,organization_id,project_id,title,description,status,priority,due_date,assignee_user_id,archived,version,created_at,updated_at) ON app.tasks TO app_web;
GRANT UPDATE(title,description,status,priority,due_date,assignee_user_id,archived,version,updated_at) ON app.tasks TO app_web;
ALTER TABLE app.tasks ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.tasks FORCE ROW LEVEL SECURITY;
CREATE POLICY task_select ON app.tasks FOR SELECT TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY task_insert ON app.tasks FOR INSERT TO app_web WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY task_update ON app.tasks FOR UPDATE TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id()) WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
