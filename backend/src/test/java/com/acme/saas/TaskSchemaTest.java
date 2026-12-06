package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.organizations.OrganizationService;
import com.acme.saas.projects.ProjectService;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest
class TaskSchemaTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired OrganizationService organizations;
  @Autowired ProjectService projects;

  @Test
  void taskScopeAndNullableAssigneeAreConstrainedByImmediateTenantCompositeFks() throws Exception {
    assertThat(jdbc.queryForObject("select to_regclass('app.tasks') is not null", Boolean.class))
        .isTrue();
    var f = WorkFixture.create(jdbc, encoder, organizations);
    UUID project = projects.create(f.owner(), f.org(), "Task SQL A", "").id(),
        peer = projects.create(f.owner(), f.org(), "Task SQL peer", "").id(),
        foreign = projects.create(f.outsider(), f.foreignOrg(), "Task SQL B", "").id();
    projects.add(f.owner(), f.org(), peer, f.member());
    UUID task = UUID.randomUUID(), other = UUID.randomUUID();
    try (var c = OrganizationSqlTest.web()) {
      OrganizationSqlTest.context(c, f.owner(), f.org());
      OrganizationSqlTest.sql(
          c,
          "insert into app.tasks(id,organization_id,project_id,title,description) values ('"
              + task
              + "','"
              + f.org()
              + "','"
              + project
              + "','SQL task','')");
      OrganizationSqlTest.sql(
          c, "update app.tasks set assignee_user_id='" + f.owner() + "' where id='" + task + "'");
      c.commit();
      OrganizationSqlTest.context(c, f.outsider(), f.foreignOrg());
      OrganizationSqlTest.sql(
          c,
          "insert into app.tasks(id,organization_id,project_id,title,description) values ('"
              + other
              + "','"
              + f.foreignOrg()
              + "','"
              + foreign
              + "','Foreign task','')");
      c.commit();
      for (UUID user : List.of(f.admin(), f.member(), f.outsider())) {
        OrganizationSqlTest.context(c, f.owner(), f.org());
        assertThatThrownBy(
                () ->
                    OrganizationSqlTest.sql(
                        c,
                        "update app.tasks set assignee_user_id='"
                            + user
                            + "' where id='"
                            + task
                            + "'"))
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("23503");
        c.rollback();
      }
      OrganizationSqlTest.context(c, f.owner(), f.org());
      assertThatThrownBy(
              () ->
                  OrganizationSqlTest.sql(
                      c,
                      "insert into app.tasks(id,organization_id,project_id,title) values ('"
                          + UUID.randomUUID()
                          + "','"
                          + f.org()
                          + "','"
                          + foreign
                          + "','Wrong project')"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23503");
      c.rollback();
      for (String statement :
          List.of(
              "update app.tasks set organization_id='"
                  + f.foreignOrg()
                  + "' where id='"
                  + task
                  + "'",
              "update app.tasks set project_id='" + peer + "' where id='" + task + "'",
              "update app.tasks set created_at=clock_timestamp() where id='" + task + "'",
              "delete from app.tasks where id='" + task + "'",
              "insert into app.tasks(id,organization_id,project_id,title) values ('"
                  + UUID.randomUUID()
                  + "','"
                  + f.foreignOrg()
                  + "','"
                  + foreign
                  + "','Cross tenant')")) {
        OrganizationSqlTest.context(c, f.owner(), f.org());
        assertThatThrownBy(() -> OrganizationSqlTest.sql(c, statement))
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("42501");
        c.rollback();
      }
      OrganizationSqlTest.context(c, f.owner(), f.org());
      assertThatThrownBy(
              () ->
                  OrganizationSqlTest.sql(
                      c,
                      "delete from app.project_members where organization_id='"
                          + f.org()
                          + "' and project_id='"
                          + project
                          + "' and user_id='"
                          + f.owner()
                          + "'"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23503");
      c.rollback();
      OrganizationSqlTest.context(c, f.owner(), f.org());
      OrganizationSqlTest.sql(
          c, "update app.tasks set assignee_user_id=null where id='" + task + "'");
      assertThat(OrganizationSqlTest.count(c, "select count(*) from app.tasks")).isEqualTo(1);
      assertThat(
              OrganizationSqlTest.count(
                  c, "select count(*) from app.tasks where id='" + other + "'"))
          .isZero();
      c.rollback();
      OrganizationSqlTest.context(c, f.owner(), f.org());
      assertThatThrownBy(
              () ->
                  OrganizationSqlTest.sql(
                      c, "update app.tasks set status='INVALID' where id='" + task + "'"))
          .isInstanceOf(SQLException.class)
          .extracting(e -> ((SQLException) e).getSQLState())
          .isEqualTo("23514");
      c.rollback();
      assertThat(OrganizationSqlTest.count(c, "select count(*) from app.tasks")).isZero();
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from pg_class where oid='app.tasks'::regclass and relrowsecurity and relforcerowsecurity and relowner<>current_user::regrole"))
          .isEqualTo(1);
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from pg_constraint where conrelid='app.tasks'::regclass and contype='f' and not condeferrable and confdeltype='a' and confupdtype='a'"))
          .isEqualTo(2);
    }
  }
}
