package com.acme.saas.platform.recovery;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Connection;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

/** Explicit offline operator process. No Spring bean, runtime credential or HTTP entry point. */
public final class RecoveryOperations {
  private record User(UUID id, long version, boolean verified) {}

  private record Organization(UUID id, UUID owner) {}

  private record Membership(UUID organization, UUID actor, String role) {}

  private record Project(UUID id, UUID organization) {}

  private record Collaborator(UUID organization, UUID project, UUID actor) {}

  private record Proof(
      int format,
      String capturedAt,
      List<User> users,
      List<Organization> organizations,
      List<Membership> memberships,
      List<Project> projects,
      List<Collaborator> collaborators,
      String catalog) {}

  private static final JsonMapper JSON =
      JsonMapper.builder()
          .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
          .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
          .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
          .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
          .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
          .build();

  private RecoveryOperations() {}

  private static JdbcTemplate jdbc(Connection c) {
    return new JdbcTemplate(new SingleConnectionDataSource(c, true));
  }

  private static void requireOperator(Connection c) throws Exception {
    if (!c.getAutoCommit()
        || !Boolean.TRUE.equals(
            jdbc(c)
                .queryForObject(
                    "select rolsuper from pg_roles where rolname=current_user", Boolean.class)))
      throw closed("A dedicated administrator connection is required");
  }

  private static void quarantine(JdbcTemplate j) {
    if (j.queryForObject(
                "select count(*) from pg_roles where rolname in ('app_web','app_mailer') and not rolcanlogin",
                Long.class)
            != 2
        || j.queryForObject(
                "select count(*) from pg_stat_activity where usename in ('app_web','app_mailer')",
                Long.class)
            != 0) throw closed("Runtime roles must be NOLOGIN with no live connections");
    if (j.queryForObject(
                "select count(*) from pg_roles where rolname in ('app_web','app_mailer') and (rolsuper or rolbypassrls or rolinherit or rolcreatedb or rolcreaterole or rolreplication)",
                Long.class)
            != 0
        || j.queryForObject(
                "select count(*) from pg_auth_members m join pg_roles r on r.oid in (m.member,m.roleid) where r.rolname in ('app_web','app_mailer')",
                Long.class)
            != 0)
      throw closed("Runtime roles have unexpected administrative privileges or memberships");
  }

  public static void checkQuarantine(Connection c) throws Exception {
    requireOperator(c);
    quarantine(jdbc(c));
  }

  public static String snapshot(Connection c) throws Exception {
    requireOperator(c);
    c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
    c.setAutoCommit(false);
    try {
      var j = jdbc(c);
      var p =
          new Proof(
              1,
              j.queryForObject("select clock_timestamp()", java.sql.Timestamp.class)
                  .toInstant()
                  .toString(),
              j.query(
                  "select id,security_version,email_verified from identity.users order by id",
                  (r, n) -> new User(r.getObject(1, UUID.class), r.getLong(2), r.getBoolean(3))),
              j.query(
                  "select id,owner_user_id from app.organizations order by id",
                  (r, n) ->
                      new Organization(r.getObject(1, UUID.class), r.getObject(2, UUID.class))),
              j.query(
                  "select organization_id,user_id,base_role from app.memberships order by organization_id,user_id",
                  (r, n) ->
                      new Membership(
                          r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3))),
              j.query(
                  "select id,organization_id from app.projects order by id",
                  (r, n) -> new Project(r.getObject(1, UUID.class), r.getObject(2, UUID.class))),
              j.query(
                  "select organization_id,project_id,user_id from app.project_members order by organization_id,project_id,user_id",
                  (r, n) ->
                      new Collaborator(
                          r.getObject(1, UUID.class),
                          r.getObject(2, UUID.class),
                          r.getObject(3, UUID.class))),
              catalog(j));
      String result = JSON.writeValueAsString(p);
      c.commit();
      return result;
    } finally {
      c.rollback();
      c.setAutoCommit(true);
      c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
    }
  }

  private static Proof parse(Connection connection, String text, String sha, Instant backup)
      throws Exception {
    if (text == null
        || text.length() > 5_000_000
        || sha == null
        || !sha.matches("[0-9a-f]{64}")
        || backup == null) throw closed("Approved recovery evidence is required");
    byte[] actual =
        MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
    if (!MessageDigest.isEqual(actual, HexFormat.of().parseHex(sha)))
      throw closed("Recovery evidence digest mismatch");
    try {
      Proof p = JSON.readValue(text, Proof.class);
      Instant capture = Instant.parse(p.capturedAt());
      if (p.format() != 1
          || !capture.isAfter(backup)
          || capture.isAfter(
              jdbc(connection)
                  .queryForObject("select clock_timestamp()", java.sql.Timestamp.class)
                  .toInstant()
                  .plusSeconds(60))) throw closed("Evidence must postdate the completed backup");
      return p;
    } catch (RuntimeException invalid) {
      throw closed("Invalid recovery evidence");
    }
  }

  private static void stage(JdbcTemplate j, Proof p) throws Exception {
    if (!Objects.equals(p.catalog(), catalog(j)))
      throw closed("Restored security catalog differs from approved evidence");
    j.execute(
        "create temporary table recovery_users(id uuid primary key,version bigint not null check(version>=0),verified boolean not null) on commit drop");
    j.execute(
        "create temporary table recovery_orgs(id uuid primary key,owner uuid not null references recovery_users(id)) on commit drop");
    j.execute(
        "create temporary table recovery_members(organization uuid references recovery_orgs(id),actor uuid references recovery_users(id),role text not null check(role in ('ADMIN','MEMBER')),primary key(organization,actor)) on commit drop");
    j.execute(
        "create temporary table recovery_projects(id uuid primary key,organization uuid not null references recovery_orgs(id),unique(organization,id)) on commit drop");
    j.execute(
        "create temporary table recovery_collaborators(organization uuid,project uuid,actor uuid,primary key(organization,project,actor),foreign key(organization,project) references recovery_projects(organization,id),foreign key(organization,actor) references recovery_members(organization,actor)) on commit drop");
    for (var u : p.users())
      j.update("insert into recovery_users values (?,?,?)", u.id(), u.version(), u.verified());
    for (var o : p.organizations())
      j.update("insert into recovery_orgs values (?,?)", o.id(), o.owner());
    for (var m : p.memberships())
      j.update(
          "insert into recovery_members values (?,?,?)", m.organization(), m.actor(), m.role());
    for (var x : p.projects())
      j.update("insert into recovery_projects values (?,?)", x.id(), x.organization());
    for (var x : p.collaborators())
      j.update(
          "insert into recovery_collaborators values (?,?,?)",
          x.organization(),
          x.project(),
          x.actor());
    for (String table : List.of("users", "organizations", "projects")) {
      String restored = table.equals("users") ? "identity.users" : "app." + table;
      String desired =
          switch (table) {
            case "users" -> "recovery_users";
            case "organizations" -> "recovery_orgs";
            default -> "recovery_projects";
          };
      if (Boolean.TRUE.equals(
          j.queryForObject(
              "select exists((select id from "
                  + restored
                  + " except select id from "
                  + desired
                  + ") union all (select id from "
                  + desired
                  + " except select id from "
                  + restored
                  + "))",
              Boolean.class))) throw closed("Evidence must cover the exact restored dataset");
    }
    if (j.queryForObject(
                "select count(*) from recovery_orgs o where not exists(select 1 from recovery_members m where m.organization=o.id and m.actor=o.owner)",
                Long.class)
            != 0
        || j.queryForObject(
                "select count(*) from recovery_projects r join app.projects p on p.id=r.id where r.organization<>p.organization_id",
                Long.class)
            != 0) throw closed("Invalid ownership or project evidence");
  }

  private static String catalog(JdbcTemplate j) throws Exception {
    return HexFormat.of()
        .formatHex(
            MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(catalogRows(j))));
  }

  private static List<Object> catalogRows(JdbcTemplate j) throws Exception {
    // Stable logical definitions only: no OIDs, passwords, row data or connection LOGIN state.
    var definitions = new ArrayList<Object>();
    for (String query :
        List.of(
            "select rolname,rolsuper,rolinherit,rolcreaterole,rolcreatedb,rolreplication,rolbypassrls,rolconfig from pg_roles where rolname in ('app_web','app_mailer') order by rolname",
            "select nspname,pg_get_userbyid(nspowner) as owner,(select string_agg(concat(a.grantee::regrole::text,'|',a.privilege_type,'|',a.is_grantable),',' order by a.grantee::regrole::text,a.privilege_type,a.is_grantable) from aclexplode(coalesce(nspacl,acldefault('n',nspowner))) a) as privileges from pg_namespace where nspname in ('app','identity','delivery','migration','public') order by nspname",
            "select table_schema,table_name,column_name,ordinal_position,is_nullable,data_type,udt_schema,udt_name,character_maximum_length,column_default,is_generated,generation_expression from information_schema.columns where table_schema in ('app','identity','delivery','migration') order by table_schema,table_name,ordinal_position",
            "select n.nspname,c.relname,c.relkind,pg_get_userbyid(c.relowner) as owner,c.relrowsecurity,c.relforcerowsecurity from pg_class c join pg_namespace n on n.oid=c.relnamespace where n.nspname in ('app','identity','delivery','migration') order by n.nspname,c.relname",
            "select schemaname,tablename,policyname,permissive,roles::text,cmd,qual,with_check from pg_policies where schemaname in ('app','identity','delivery') order by schemaname,tablename,policyname",
            "select distinct table_schema,table_name,grantee,privilege_type,is_grantable from information_schema.table_privileges where table_schema in ('app','identity','delivery','migration') order by table_schema,table_name,grantee,privilege_type,is_grantable",
            "select distinct table_schema,table_name,column_name,grantee,privilege_type,is_grantable from information_schema.column_privileges where table_schema in ('app','identity','delivery','migration') order by table_schema,table_name,column_name,grantee,privilege_type,is_grantable",
            "select n.nspname,c.relname,k.conname,pg_get_constraintdef(k.oid,true) as definition,k.condeferrable,k.condeferred,k.convalidated from pg_constraint k join pg_class c on c.oid=k.conrelid join pg_namespace n on n.oid=c.relnamespace where n.nspname in ('app','identity','delivery') order by n.nspname,c.relname,k.conname",
            "select n.nspname,c.relname,t.tgname,t.tgenabled,pg_get_triggerdef(t.oid,true) as definition from pg_trigger t join pg_class c on c.oid=t.tgrelid join pg_namespace n on n.oid=c.relnamespace where not t.tgisinternal and n.nspname in ('app','identity','delivery') order by n.nspname,c.relname,t.tgname",
            "select n.nspname,c.relname,x.relname,i.indisunique,i.indisvalid,i.indisready,i.indimmediate,pg_get_indexdef(i.indexrelid) as definition,pg_get_expr(i.indpred,i.indrelid) as predicate from pg_index i join pg_class c on c.oid=i.indrelid join pg_class x on x.oid=i.indexrelid join pg_namespace n on n.oid=c.relnamespace where n.nspname in ('app','identity','delivery','migration') order by n.nspname,c.relname,x.relname",
            "select n.nspname,p.proname,pg_get_function_identity_arguments(p.oid) as args,pg_get_functiondef(p.oid) as definition,pg_get_userbyid(p.proowner) as owner,(select string_agg(concat(a.grantee::regrole::text,'|',a.privilege_type,'|',a.is_grantable),',' order by a.grantee::regrole::text,a.privilege_type,a.is_grantable) from aclexplode(coalesce(p.proacl,acldefault('f',p.proowner))) a) as privileges from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname in ('app','identity','delivery') order by n.nspname,p.proname,args",
            "select pg_get_userbyid(datdba) as owner,(select string_agg(concat(a.grantee::regrole::text,'|',a.privilege_type,'|',a.is_grantable),',' order by a.grantee::regrole::text,a.privilege_type,a.is_grantable) from aclexplode(coalesce(datacl,acldefault('d',datdba))) a) as privileges from pg_database where datname=current_database()"))
      definitions.add(
          j.query(
              query,
              (r, n) -> {
                var row = new ArrayList<String>();
                for (int i = 1; i <= r.getMetaData().getColumnCount(); i++)
                  row.add(
                      query.contains("pg_get_constraintdef(")
                              && r.getMetaData().getColumnLabel(i).equals("definition")
                          ? canonicalStringArrays(r.getString(i))
                          : r.getString(i));
                return row;
              }));
    return definitions;
  }

  private static String canonicalStringArrays(String value) {
    if (value == null) return null;
    // pg_dump/reparse can move a varchar[]→text[] cast to each literal element.
    // Normalize only unbounded varchar string-literal arrays; retain all other SQL.
    var array =
        java.util.regex.Pattern.compile(
                "ARRAY\\[(?:'(?:[^']|'')*'::character varying(?:::text)?(?:, )?)+\\](?:::text\\[\\])?")
            .matcher(value);
    var result = new StringBuffer();
    while (array.find()) {
      boolean textResult =
          array.group().endsWith("::text[]")
              || java.util.regex.Pattern.compile(
                      "ARRAY\\[(?:'(?:[^']|'')*'::character varying::text(?:, )?)+\\]")
                  .matcher(array.group())
                  .matches();
      if (!textResult) {
        array.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(array.group()));
        continue;
      }
      String normalized =
          array
              .group()
              .replaceAll("('(?:[^']|'')*')::character varying(?:::text)?", "$1")
              .replaceFirst("\\]::text\\[\\]$", "]");
      array.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(normalized));
    }
    array.appendTail(result);
    return result.toString();
  }

  private static void begin(Connection c) throws Exception {
    requireOperator(c);
    c.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
    c.setAutoCommit(false);
    jdbc(c).execute("select pg_advisory_xact_lock(1919191919)");
    quarantine(jdbc(c));
  }

  private static void finish(Connection c) throws Exception {
    c.rollback();
    c.setAutoCommit(true);
    c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
  }

  public static void reconcile(Connection c, String text, String sha, Instant backup)
      throws Exception {
    Proof proof = parse(c, text, sha, backup);
    try {
      begin(c);
      var j = jdbc(c);
      stage(j, proof);
      // Runtime roles cannot reconnect; all writes and their receipt commit atomically.
      var encoder = new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
      var random = new SecureRandom();
      for (var user : proof.users()) {
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String unusable =
            "{argon2id}"
                + encoder.encode(Base64.getUrlEncoder().withoutPadding().encodeToString(secret));
        j.update(
            "update identity.users set password_hash=?,must_reset_password=true,email_verified=email_verified and ?,security_version=greatest(security_version,?)+1,updated_at=clock_timestamp() where id=?",
            unusable,
            user.verified(),
            user.version(),
            user.id());
      }
      j.update("delete from identity.auth_sessions");
      j.update("delete from identity.spring_session");
      j.update("update identity.tokens set state='REVOKED' where state='PENDING'");
      j.update("update app.invitations set state='REVOKED' where state='PENDING'");
      j.update(
          "update delivery.email_outbox set state='CANCELLED',payload=null,nonce=null,key_id=null,lease_id=null,lease_until=null,updated_at=clock_timestamp()");
      j.update(
          "insert into app.memberships(organization_id,user_id,base_role) select organization,actor,role from recovery_members where true on conflict(organization_id,user_id) do update set base_role=excluded.base_role");
      j.update(
          "update app.organizations o set owner_user_id=r.owner,version=o.version+1,updated_at=clock_timestamp() from recovery_orgs r where o.id=r.id and o.owner_user_id<>r.owner");
      j.update(
          "insert into app.project_members(organization_id,project_id,user_id) select organization,project,actor from recovery_collaborators where true on conflict do nothing");
      j.update(
          "update app.tasks t set assignee_user_id=null,version=t.version+1,updated_at=clock_timestamp() where assignee_user_id is not null and not exists(select 1 from recovery_collaborators r where r.organization=t.organization_id and r.project=t.project_id and r.actor=t.assignee_user_id)");
      j.update(
          "delete from app.project_members p where not exists(select 1 from recovery_collaborators r where r.organization=p.organization_id and r.project=p.project_id and r.actor=p.user_id)");
      j.update(
          "delete from app.memberships m where not exists(select 1 from recovery_members r where r.organization=m.organization_id and r.actor=m.user_id)");
      j.execute("set constraints app.fk_org_owner immediate");
      j.update(
          "insert into identity.security_events(id,action,details) values (?,'RESTORE_RECONCILED',?::jsonb)",
          UUID.randomUUID(),
          JSON.writeValueAsString(Map.of("proofSha", sha, "backupCompletedAt", backup.toString())));
      verify(j, sha, backup);
      c.commit();
    } catch (Exception invalid) {
      throw new IllegalStateException("Recovery closed: reconciliation failed", invalid);
    } finally {
      if (!c.getAutoCommit()) finish(c);
    }
  }

  private static void verify(JdbcTemplate j, String sha, Instant backup) {
    if (j.queryForObject(
            "select count(*) from identity.security_events where action='RESTORE_RECONCILED' and details->>'proofSha'=? and details->>'backupCompletedAt'=?",
            Long.class,
            sha,
            backup.toString())
        < 1) throw closed("No matching reconciliation receipt");
    if (j.queryForObject(
                "select count(*) from identity.users u join recovery_users r on r.id=u.id where not u.must_reset_password or u.security_version<=r.version or (u.email_verified and not r.verified)",
                Long.class)
            != 0
        || j.queryForObject("select count(*) from identity.auth_sessions", Long.class) != 0
        || j.queryForObject("select count(*) from identity.spring_session", Long.class) != 0
        || j.queryForObject(
                "select count(*) from identity.tokens where state='PENDING'", Long.class)
            != 0
        || j.queryForObject(
                "select count(*) from app.invitations where state='PENDING'", Long.class)
            != 0
        || j.queryForObject(
                "select count(*) from delivery.email_outbox where payload is not null or key_id is not null or nonce is not null or state in ('PENDING','PROCESSING')",
                Long.class)
            != 0) throw closed("Restored security state is not sanitized");
    for (String pair :
        List.of(
            "select id,owner_user_id from app.organizations|select id,owner from recovery_orgs",
            "select organization_id,user_id,base_role from app.memberships|select organization,actor,role from recovery_members",
            "select organization_id,project_id,user_id from app.project_members|select organization,project,actor from recovery_collaborators")) {
      String[] q = pair.split("\\|");
      if (Boolean.TRUE.equals(
          j.queryForObject(
              "select exists(("
                  + q[0]
                  + " except "
                  + q[1]
                  + ") union all ("
                  + q[1]
                  + " except "
                  + q[0]
                  + "))",
              Boolean.class))) throw closed("Restored ACLs differ from approved evidence");
    }
    if (j.queryForObject(
                "select count(*) from pg_roles where rolname in ('app_web','app_mailer') and (rolsuper or rolbypassrls or rolinherit)",
                Long.class)
            != 0
        || j.queryForObject(
                "select count(*) from pg_class c join pg_namespace n on n.oid=c.relnamespace where n.nspname='app' and c.relname in ('organizations','memberships','invitations','projects','project_members','tasks','audit_events') and c.relrowsecurity and c.relforcerowsecurity",
                Long.class)
            != 7) throw closed("Runtime isolation catalog mismatch");
  }

  public static void release(Connection c, String text, String sha, Instant backup)
      throws Exception {
    Proof proof = parse(c, text, sha, backup);
    try {
      begin(c);
      var j = jdbc(c);
      stage(j, proof);
      verify(j, sha, backup);
      j.execute("alter role app_web login");
      j.execute("alter role app_mailer login");
      c.commit();
    } catch (Exception invalid) {
      throw new IllegalStateException("Recovery closed: release denied", invalid);
    } finally {
      if (!c.getAutoCommit()) finish(c);
    }
  }

  private static IllegalStateException closed(String message) {
    return new IllegalStateException(message);
  }
}
