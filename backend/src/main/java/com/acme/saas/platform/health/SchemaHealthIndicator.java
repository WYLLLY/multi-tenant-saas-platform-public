package com.acme.saas.platform.health;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Current V001–V008 web prerequisites, checked without reading tenant data or writing state. */
@Component("schema")
public class SchemaHealthIndicator implements HealthIndicator {
  private final JdbcTemplate jdbc;

  public SchemaHealthIndicator(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Health health() {
    try {
      boolean valid =
          Boolean.TRUE.equals(
              jdbc.queryForObject(
                  """
                    with required_tables(name, privileges) as (values
                      ('identity.users','SELECT,INSERT'),
                      ('identity.tokens','SELECT,INSERT,DELETE'),
                      ('identity.rate_limit_buckets','SELECT,INSERT,DELETE'),
                      ('identity.security_events','INSERT'),
                      ('identity.auth_sessions','SELECT,DELETE'),
                      ('identity.spring_session','SELECT,INSERT,DELETE'),
                      ('identity.spring_session_attributes','SELECT,INSERT,DELETE'),
                      ('app.organizations','SELECT'),
                      ('app.memberships','SELECT,DELETE'),
                      ('app.audit_events','SELECT'),
                      ('app.invitations','SELECT'),
                      ('app.projects','SELECT'),
                      ('app.project_members','SELECT,DELETE'),
                      ('app.tasks','SELECT')
                    ), required_columns(name, privilege, column_names) as (values
                      ('identity.users','UPDATE','display_name,password_hash,email_verified,must_reset_password,security_version,updated_at'),
                      ('identity.tokens','UPDATE','state,consumed_at'),
                      ('identity.rate_limit_buckets','UPDATE','attempts'),
                      ('identity.auth_sessions','INSERT','id,user_id,security_version'),
                      ('identity.auth_sessions','UPDATE','last_seen_at,revoked_at'),
                      ('identity.spring_session','UPDATE','session_id,last_access_time,max_inactive_interval,expiry_time,principal_name'),
                      ('identity.spring_session_attributes','UPDATE','attribute_bytes'),
                      ('delivery.email_outbox','INSERT','id,reference_id,generation,key_id,nonce,payload,expires_at'),
                      ('delivery.email_outbox','SELECT','id,reference_id,generation,state,attempts,created_at,expires_at,updated_at'),
                      ('delivery.email_outbox','UPDATE','state,key_id,nonce,payload,lease_id,lease_until,updated_at'),
                      ('app.organizations','INSERT','id,name,owner_user_id,version,updated_at'),
                      ('app.organizations','UPDATE','name,owner_user_id,version,updated_at'),
                      ('app.memberships','INSERT','organization_id,user_id,base_role'),
                      ('app.memberships','UPDATE','base_role'),
                      ('app.audit_events','INSERT','id,organization_id,actor_user_id,action,target_id,request_id,metadata'),
                      ('app.invitations','INSERT','id,organization_id,email,proposed_role,token_hash,generation,created_by,expires_at'),
                      ('app.invitations','UPDATE','token_hash,generation,state,expires_at,accepted_at'),
                      ('app.projects','INSERT','id,organization_id,name,description,archived,version,created_at,updated_at'),
                      ('app.projects','UPDATE','name,description,archived,version,updated_at'),
                      ('app.project_members','INSERT','organization_id,project_id,user_id'),
                      ('app.tasks','INSERT','id,organization_id,project_id,title,description,status,priority,due_date,assignee_user_id,archived,version,created_at,updated_at'),
                      ('app.tasks','UPDATE','title,description,status,priority,due_date,assignee_user_id,archived,version,updated_at')
                    )
                    select current_user = 'app_web'
                      and not (select rolsuper or rolbypassrls or rolcreatedb or rolcreaterole from pg_roles where rolname=current_user)
                      and not has_schema_privilege('app', 'CREATE')
                      and not has_database_privilege(current_database(), 'CREATE')
                      and not has_database_privilege(current_database(), 'TEMP')
                      and not has_table_privilege('app.infrastructure_status', 'INSERT,UPDATE,DELETE,TRUNCATE')
                      and (select ready from app.infrastructure_status where id=1)
                      and (select count(distinct version)=8 from migration.flyway_schema_history
                           where version in ('001','002','003','004','005','006','007','008') and success)
                      and not exists(select 1 from unnest(array['app','identity','delivery','migration']) s(name)
                                     where has_schema_privilege(s.name,'USAGE') is not true)
                      and has_function_privilege('app.actor_id()','EXECUTE')
                      and has_function_privilege('app.tenant_id()','EXECUTE')
                      -- PostgreSQL comma-separated privilege arguments mean ANY; require every entry.
                      and not exists(
                        select 1 from required_tables r,
                          lateral unnest(string_to_array(r.privileges,',')) p(privilege)
                        where has_table_privilege(to_regclass(r.name),p.privilege) is not true)
                      and not exists(
                        select 1 from required_columns r,
                          lateral unnest(string_to_array(r.column_names,',')) c(name)
                        where has_column_privilege(to_regclass(r.name),c.name,r.privilege) is not true)
                    """,
                  Boolean.class));
      return valid ? Health.up().build() : Health.down().build();
    } catch (RuntimeException exception) {
      return Health.down().build();
    }
  }
}
