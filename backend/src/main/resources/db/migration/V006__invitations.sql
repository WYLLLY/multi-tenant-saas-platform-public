CREATE TABLE app.invitations (
 id uuid PRIMARY KEY,
 organization_id uuid NOT NULL REFERENCES app.organizations(id),
 email varchar(254) NOT NULL CHECK(email=lower(btrim(email))),
 proposed_role varchar(6) NOT NULL CHECK(proposed_role IN ('ADMIN','MEMBER')),
 token_hash bytea NOT NULL UNIQUE CHECK(octet_length(token_hash)=32),
 generation uuid NOT NULL,
 state varchar(12) NOT NULL DEFAULT 'PENDING' CHECK(state IN ('PENDING','ACCEPTED','REVOKED','EXPIRED')),
 created_by uuid NOT NULL REFERENCES identity.users(id),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 expires_at timestamptz NOT NULL,
 accepted_at timestamptz,
 CHECK(expires_at>created_at),CHECK(state<>'ACCEPTED' OR accepted_at IS NOT NULL)
);
CREATE UNIQUE INDEX invitations_pending ON app.invitations(organization_id,email) WHERE state='PENDING';
CREATE INDEX invitations_org ON app.invitations(organization_id,created_at DESC,id);
GRANT SELECT ON app.invitations TO app_web;
GRANT INSERT(id,organization_id,email,proposed_role,token_hash,generation,created_by,expires_at) ON app.invitations TO app_web;
GRANT UPDATE(token_hash,generation,state,expires_at,accepted_at) ON app.invitations TO app_web;
ALTER TABLE app.invitations ENABLE ROW LEVEL SECURITY;
ALTER TABLE app.invitations FORCE ROW LEVEL SECURITY;
CREATE POLICY invitation_select ON app.invitations FOR SELECT TO app_web USING(app.actor_id() IS NOT NULL AND (
 organization_id=app.tenant_id() OR (
   app.tenant_id() IS NULL AND token_hash=decode(nullif(current_setting('app.invitation_hash',true),''),'hex')
   AND EXISTS(SELECT 1 FROM identity.users u WHERE u.id=app.actor_id() AND u.email=invitations.email AND u.email_verified AND NOT u.must_reset_password)
 )
));
CREATE POLICY invitation_insert ON app.invitations FOR INSERT TO app_web WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id() AND created_by=app.actor_id());
CREATE POLICY invitation_update ON app.invitations FOR UPDATE TO app_web USING(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id()) WITH CHECK(app.actor_id() IS NOT NULL AND organization_id=app.tenant_id());
