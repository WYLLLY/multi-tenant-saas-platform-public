package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.platform.migration.MigrationMain;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.*;

class MigrationCommandTest {
  private static PostgreSQLContainer database(String name) {
    return new PostgreSQLContainer(
            DockerImageName.parse(
                    "postgres:18-alpine@sha256:123b17998ccaf47e53b502e8c6a1e79afd8f579c6f3eec83c563da026f957395")
                .asCompatibleSubstituteFor("postgres"))
        .withDatabaseName(name)
        .withUsername("test_admin")
        .withPassword("disposable-admin")
        .withEnv("APP_WEB_PASSWORD", "disposable-web")
        .withEnv("APP_MIGRATOR_PASSWORD", "disposable-migrator")
        .withEnv("APP_MAILER_PASSWORD", "disposable-mailer")
        .withCopyFileToContainer(
            MountableFile.forHostPath(Path.of("../infra/postgres/01-roles.sh"), 0755),
            "/docker-entrypoint-initdb.d/01-roles.sh");
  }

  private static Flyway target(PostgreSQLContainer db, String version) {
    return Flyway.configure()
        .dataSource(db.getJdbcUrl(), "app_migrator", "disposable-migrator")
        .defaultSchema("migration")
        .createSchemas(false)
        .cleanDisabled(true)
        .target(version)
        .load();
  }

  @Test
  void separateMigrationProcessBootstrapsSchemaAndIsRepeatable() throws Exception {
    try (var db = database("migration_test")) {
      db.start();
      assertThat(MigrationMain.migrate(db.getJdbcUrl(), "disposable-migrator")).isEqualTo(8);
      assertThat(MigrationMain.migrate(db.getJdbcUrl(), "disposable-migrator")).isZero();
      try (var web = DriverManager.getConnection(db.getJdbcUrl(), "app_web", "disposable-web")) {
        var rows =
            web.createStatement()
                .executeQuery("select ready from app.infrastructure_status where id=1");
        assertThat(rows.next()).isTrue();
        assertThat(rows.getBoolean(1)).isTrue();
      }
      assertThatThrownBy(() -> MigrationMain.migrate(db.getJdbcUrl(), "wrong-password"))
          .isInstanceOf(RuntimeException.class);
    }
  }

  @Test
  void populatedM1DatabaseUpgradesWithoutRuntimeDdlCredentials() throws Exception {
    try (var db = database("upgrade_m1")) {
      db.start();
      assertThat(target(db, "001").migrate().migrationsExecuted).isEqualTo(1);
      try (var web = DriverManager.getConnection(db.getJdbcUrl(), "app_web", "disposable-web")) {
        assertThat(
                OrganizationSqlTest.count(
                    web, "select count(*) from app.infrastructure_status where ready"))
            .isEqualTo(1);
      }
      assertThat(MigrationMain.migrate(db.getJdbcUrl(), "disposable-migrator")).isEqualTo(7);
      assertThat(MigrationMain.migrate(db.getJdbcUrl(), "disposable-migrator")).isZero();
      try (var web = DriverManager.getConnection(db.getJdbcUrl(), "app_web", "disposable-web")) {
        assertThat(
                OrganizationSqlTest.count(
                    web, "select count(*) from migration.flyway_schema_history where success"))
            .isEqualTo(8);
      }
    }
  }

  @Test
  void populatedM2OwnershipAndMembershipSurviveProjectTaskUpgrade() throws Exception {
    try (var db = database("upgrade_m2")) {
      db.start();
      assertThat(target(db, "006").migrate().migrationsExecuted).isEqualTo(6);
      UUID actor = UUID.randomUUID(), org = UUID.randomUUID();
      try (var admin =
          DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
        admin.setAutoCommit(false);
        OrganizationSqlTest.sql(
            admin,
            "insert into identity.users(id,email,display_name,password_hash,email_verified) values ('"
                + actor
                + "','"
                + actor
                + "@example.test','Existing M2','unusable',true)");
        OrganizationSqlTest.sql(
            admin,
            "insert into app.organizations(id,name,owner_user_id) values ('"
                + org
                + "','Existing M2','"
                + actor
                + "')");
        OrganizationSqlTest.sql(
            admin,
            "insert into app.memberships(organization_id,user_id,base_role) values ('"
                + org
                + "','"
                + actor
                + "','ADMIN')");
        admin.commit();
      }
      assertThat(MigrationMain.migrate(db.getJdbcUrl(), "disposable-migrator")).isEqualTo(2);
      assertThat(MigrationMain.migrate(db.getJdbcUrl(), "disposable-migrator")).isZero();
      try (var web = DriverManager.getConnection(db.getJdbcUrl(), "app_web", "disposable-web")) {
        OrganizationSqlTest.context(web, actor, org);
        assertThat(
                OrganizationSqlTest.count(
                    web,
                    "select count(*) from app.organizations where id='"
                        + org
                        + "' and owner_user_id='"
                        + actor
                        + "'"))
            .isEqualTo(1);
        assertThat(
                OrganizationSqlTest.count(
                    web,
                    "select count(*) from app.memberships where organization_id='"
                        + org
                        + "' and user_id='"
                        + actor
                        + "' and base_role='ADMIN'"))
            .isEqualTo(1);
        assertThat(OrganizationSqlTest.count(web, "select count(*) from app.projects")).isZero();
        assertThat(OrganizationSqlTest.count(web, "select count(*) from app.tasks")).isZero();
      }
    }
  }

  @Test
  void populatedM3DatabaseRemainsIntactWithoutAM4FunctionalMigration() throws Exception {
    try (var db = database("upgrade_m3")) {
      db.start();
      assertThat(target(db, "008").migrate().migrationsExecuted).isEqualTo(8);
      UUID actor = UUID.randomUUID(),
          org = UUID.randomUUID(),
          project = UUID.randomUUID(),
          task = UUID.randomUUID();
      try (var admin =
          DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword())) {
        admin.setAutoCommit(false);
        OrganizationSqlTest.sql(
            admin,
            "insert into identity.users(id,email,display_name,password_hash,email_verified) values ('"
                + actor
                + "','"
                + actor
                + "@example.test','Existing M3','unusable',true)");
        OrganizationSqlTest.sql(
            admin,
            "insert into app.organizations(id,name,owner_user_id) values ('"
                + org
                + "','Existing M3','"
                + actor
                + "')");
        OrganizationSqlTest.sql(
            admin,
            "insert into app.memberships(organization_id,user_id,base_role) values ('"
                + org
                + "','"
                + actor
                + "','ADMIN')");
        OrganizationSqlTest.sql(
            admin,
            "insert into app.projects(id,organization_id,name) values ('"
                + project
                + "','"
                + org
                + "','Existing project')");
        OrganizationSqlTest.sql(
            admin,
            "insert into app.project_members(organization_id,project_id,user_id) values ('"
                + org
                + "','"
                + project
                + "','"
                + actor
                + "')");
        OrganizationSqlTest.sql(
            admin,
            "insert into app.tasks(id,organization_id,project_id,title,assignee_user_id) values ('"
                + task
                + "','"
                + org
                + "','"
                + project
                + "','Existing assigned task','"
                + actor
                + "')");
        admin.commit();
      }
      assertThat(MigrationMain.migrate(db.getJdbcUrl(), "disposable-migrator")).isZero();
      try (var web = DriverManager.getConnection(db.getJdbcUrl(), "app_web", "disposable-web")) {
        OrganizationSqlTest.context(web, actor, org);
        assertThat(
                OrganizationSqlTest.count(
                    web,
                    "select count(*) from app.tasks where id='"
                        + task
                        + "' and assignee_user_id='"
                        + actor
                        + "'"))
            .isEqualTo(1);
        OrganizationSqlTest.context(web, actor, UUID.randomUUID());
        assertThat(OrganizationSqlTest.count(web, "select count(*) from app.tasks")).isZero();
      }
    }
  }
}
