package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;

import com.acme.saas.organizations.OrganizationService;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

record WorkFixture(UUID owner, UUID admin, UUID member, UUID outsider, UUID org, UUID foreignOrg) {
  static final String PASSWORD = "Correct-Horse-2026";

  static WorkFixture create(
      JdbcTemplate jdbc, PasswordEncoder encoder, OrganizationService organizations)
      throws Exception {
    jdbc.update("delete from identity.rate_limit_buckets");
    UUID owner = UUID.randomUUID(),
        admin = UUID.randomUUID(),
        member = UUID.randomUUID(),
        outsider = UUID.randomUUID();
    for (UUID id : List.of(owner, admin, member, outsider))
      jdbc.update(
          "insert into identity.users(id,email,display_name,password_hash,email_verified) values (?,?,?, ?,true)",
          id,
          id + "@example.test",
          "Work test",
          encoder.encode(PASSWORD));
    UUID org = organizations.create(owner, "Work A").id(),
        other = organizations.create(outsider, "Work B").id();
    try (var c = OrganizationSqlTest.admin()) {
      OrganizationSqlTest.sql(
          c,
          "insert into app.memberships(organization_id,user_id,base_role) values ('"
              + org
              + "','"
              + admin
              + "','ADMIN'),('"
              + org
              + "','"
              + member
              + "','MEMBER')");
    }
    return new WorkFixture(owner, admin, member, outsider, org, other);
  }

  ApiBrowser browser(int port, UUID user) throws Exception {
    var b = new ApiBrowser(port);
    assertThat(b.login(user + "@example.test", PASSWORD)).isEqualTo(200);
    return b;
  }

  String root() {
    return "/api/v1/organizations/" + org;
  }
}
