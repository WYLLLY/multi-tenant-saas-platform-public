CREATE TABLE app.projects (
 id uuid PRIMARY KEY NOT DEFERRABLE,
 organization_id uuid NOT NULL REFERENCES app.organizations(id),
 name varchar(200) NOT NULL CHECK(length(btrim(name))>0),
 description text NOT NULL DEFAULT '' CHECK(length(description)<=10000),
 archived boolean NOT NULL DEFAULT false,
 version bigint NOT NULL DEFAULT 0 CHECK(version>=0),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 CONSTRAINT uq_projects_tenant_id UNIQUE(organization_id,id) NOT DEFERRABLE
);
CREATE INDEX projects_org_active_name ON app.projects(organization_id,archived,name,id);
CREATE TABLE app.project_members (
 organization_id uuid NOT NULL,
 project_id uuid NOT NULL,
 user_id uuid NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(organization_id,project_id,user_id) NOT DEFERRABLE,
 FOREIGN KEY(organization_id,project_id) REFERENCES app.projects(organization_id,id) ON DELETE NO ACTION ON UPDATE NO ACTION,
 FOREIGN KEY(organization_id,user_id) REFERENCES app.memberships(organization_id,user_id) ON DELETE NO ACTION ON UPDATE NO ACTION
);
CREATE INDEX project_members_user ON app.project_members(organization_id,user_id,project_id);
GRANT SELECT ON app.projects,app.project_members TO app_web;
GRANT INSERT(id,organization_id,name,description,archived,version,created_at,updated_at) ON app.projects TO app_web;
GRANT UPDATE(name,description,archived,version,updated_at) ON app.projects TO app_web;
GRANT INSERT(organization_id,project_id,user_id),DELETE ON app.project_members TO app_web;
ALTER TABLE app.projects ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.projects FORCE ROW LEVEL SECURITY;
CREATE POLICY project_select ON app.projects FOR SELECT TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY project_insert ON app.projects FOR INSERT TO app_web WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY project_update ON app.projects FOR UPDATE TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id()) WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
ALTER TABLE app.project_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.project_members FORCE ROW LEVEL SECURITY;
CREATE POLICY project_member_select ON app.project_members FOR SELECT TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY project_member_insert ON app.project_members FOR INSERT TO app_web WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY project_member_delete ON app.project_members FOR DELETE TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
