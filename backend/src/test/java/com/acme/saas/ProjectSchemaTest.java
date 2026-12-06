package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.organizations.OrganizationService;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;

@SpringBootTest
class ProjectSchemaTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Autowired JdbcTemplate jdbc;
  @Autowired PasswordEncoder encoder;
  @Autowired OrganizationService organizations;

  @Test
  void projectSchemaForcesTenantRlsAndImmediateCompositeRelations() throws Exception {
    assertThat(jdbc.queryForObject("select to_regclass('app.projects') is not null", Boolean.class))
        .isTrue();
    var f = WorkFixture.create(jdbc, encoder, organizations);
    UUID project = UUID.randomUUID(), foreign = UUID.randomUUID();
    try (var c = OrganizationSqlTest.web()) {
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from pg_class where oid in ('app.projects'::regclass,'app.project_members'::regclass) and relrowsecurity and relforcerowsecurity and relowner<>current_user::regrole"))
          .isEqualTo(2);
      OrganizationSqlTest.context(c, f.owner(), f.org());
      OrganizationSqlTest.sql(
          c,
          "insert into app.projects(id,organization_id,name,description) values ('"
              + project
              + "','"
              + f.org()
              + "','SQL project','')");
      OrganizationSqlTest.sql(
          c,
          "insert into app.project_members(organization_id,project_id,user_id) values ('"
              + f.org()
              + "','"
              + project
              + "','"
              + f.member()
              + "')");
      c.commit();
      OrganizationSqlTest.context(c, f.outsider(), f.foreignOrg());
      OrganizationSqlTest.sql(
          c,
          "insert into app.projects(id,organization_id,name,description) values ('"
              + foreign
              + "','"
              + f.foreignOrg()
              + "','Foreign','')");
      c.commit();
      OrganizationSqlTest.context(c, f.owner(), f.org());
      assertThat(
              OrganizationSqlTest.count(
                  c, "select count(*) from app.projects where id='" + foreign + "'"))
          .isZero();
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "with changed as(update app.projects set name='Leak' where id='"
                      + foreign
                      + "' returning id) select count(*) from changed"))
          .isZero();
      c.rollback();
      for (String statement :
          List.of(
              "insert into app.project_members(organization_id,project_id,user_id) values ('"
                  + f.org()
                  + "','"
                  + foreign
                  + "','"
                  + f.member()
                  + "')",
              "insert into app.project_members(organization_id,project_id,user_id) values ('"
                  + f.org()
                  + "','"
                  + project
                  + "','"
                  + f.outsider()
                  + "')")) {
        OrganizationSqlTest.context(c, f.owner(), f.org());
        assertThatThrownBy(() -> OrganizationSqlTest.sql(c, statement))
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("23503");
        c.rollback();
      }
      for (String statement :
          List.of(
              "update app.projects set organization_id='"
                  + f.foreignOrg()
                  + "' where id='"
                  + project
                  + "'",
              "update app.projects set created_at=clock_timestamp() where id='" + project + "'",
              "delete from app.projects where id='" + project + "'",
              "select * from app.project_members for share",
              "insert into app.projects(id,organization_id,name,description) values ('"
                  + UUID.randomUUID()
                  + "','"
                  + f.foreignOrg()
                  + "','Cross tenant','')")) {
        OrganizationSqlTest.context(c, f.owner(), f.org());
        assertThatThrownBy(() -> OrganizationSqlTest.sql(c, statement))
            .isInstanceOf(SQLException.class)
            .extracting(e -> ((SQLException) e).getSQLState())
            .isEqualTo("42501");
        c.rollback();
      }
      assertThat(OrganizationSqlTest.count(c, "select count(*) from app.projects")).isZero();
      assertThat(
              OrganizationSqlTest.count(
                  c,
                  "select count(*) from pg_constraint where conrelid='app.projects'::regclass and contype='u' and not condeferrable"))
          .isEqualTo(1);
    }
  }
}
