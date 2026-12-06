CREATE FUNCTION app.actor_id() RETURNS uuid LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('app.actor_user_id',true),'')::uuid $$;
CREATE FUNCTION app.tenant_id() RETURNS uuid LANGUAGE sql STABLE AS $$ SELECT nullif(current_setting('app.organization_id',true),'')::uuid $$;
REVOKE ALL ON FUNCTION app.actor_id(),app.tenant_id() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app.actor_id(),app.tenant_id() TO app_web;
CREATE TABLE app.organizations (
 id uuid PRIMARY KEY NOT DEFERRABLE,
 name varchar(200) NOT NULL CHECK(length(btrim(name))>0),
 owner_user_id uuid NOT NULL,
 version bigint NOT NULL DEFAULT 0 CHECK(version>=0),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TABLE app.memberships (
 organization_id uuid NOT NULL REFERENCES app.organizations(id) ON DELETE NO ACTION ON UPDATE NO ACTION,
 user_id uuid NOT NULL REFERENCES identity.users(id) ON DELETE NO ACTION ON UPDATE NO ACTION,
 base_role varchar(6) NOT NULL CHECK(base_role IN ('ADMIN','MEMBER')),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(organization_id,user_id) NOT DEFERRABLE
);
CREATE INDEX memberships_user ON app.memberships(user_id,organization_id);
ALTER TABLE app.organizations ADD CONSTRAINT fk_org_owner FOREIGN KEY(id,owner_user_id) REFERENCES app.memberships(organization_id,user_id) ON DELETE NO ACTION ON UPDATE NO ACTION DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE app.audit_events (
 id uuid PRIMARY KEY,
 organization_id uuid NOT NULL REFERENCES app.organizations(id),
 actor_user_id uuid NOT NULL REFERENCES identity.users(id),
 action varchar(64) NOT NULL,
 target_id uuid,
 request_id varchar(36),
 metadata jsonb NOT NULL DEFAULT '{}'::jsonb CHECK(jsonb_typeof(metadata)='object'),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX audit_events_org_time ON app.audit_events(organization_id,created_at DESC,id DESC);
GRANT SELECT ON app.organizations,app.memberships,app.audit_events TO app_web;
GRANT INSERT(id,name,owner_user_id,version,updated_at) ON app.organizations TO app_web;
GRANT UPDATE(name,owner_user_id,version,updated_at) ON app.organizations TO app_web;
GRANT INSERT(organization_id,user_id,base_role),UPDATE(base_role),DELETE ON app.memberships TO app_web;
GRANT INSERT(id,organization_id,actor_user_id,action,target_id,request_id,metadata) ON app.audit_events TO app_web;
ALTER TABLE app.memberships ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.memberships FORCE ROW LEVEL SECURITY;
CREATE POLICY membership_select ON app.memberships FOR SELECT TO app_web USING(app.actor_id() IS NOT NULL AND (organization_id=app.tenant_id() OR (app.tenant_id() IS NULL AND user_id=app.actor_id())));
CREATE POLICY membership_insert ON app.memberships FOR INSERT TO app_web WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY membership_update ON app.memberships FOR UPDATE TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id()) WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY membership_delete ON app.memberships FOR DELETE TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
ALTER TABLE app.organizations ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.organizations FORCE ROW LEVEL SECURITY;
CREATE POLICY organization_select ON app.organizations FOR SELECT TO app_web USING(app.actor_id() IS NOT NULL AND (id=app.tenant_id() OR (app.tenant_id() IS NULL AND EXISTS(SELECT 1 FROM app.memberships m WHERE m.organization_id=id AND m.user_id=app.actor_id()))));
CREATE POLICY organization_insert ON app.organizations FOR INSERT TO app_web WITH CHECK(app.actor_id() IS NOT NULL AND id=app.tenant_id());
CREATE POLICY organization_update ON app.organizations FOR UPDATE TO app_web USING(app.actor_id() IS NOT NULL AND id=app.tenant_id()) WITH CHECK(app.actor_id() IS NOT NULL AND id=app.tenant_id());
ALTER TABLE app.audit_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.audit_events FORCE ROW LEVEL SECURITY;
CREATE POLICY audit_select ON app.audit_events FOR SELECT TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
CREATE POLICY audit_insert ON app.audit_events FOR INSERT TO app_web WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id() AND actor_user_id=app.actor_id());
