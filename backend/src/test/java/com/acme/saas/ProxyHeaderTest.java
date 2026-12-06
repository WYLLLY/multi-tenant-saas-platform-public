package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "server.forward-headers-strategy=native",
      "server.tomcat.remoteip.internal-proxies=192[.]0[.]2[.]10"
    })
class ProxyHeaderTest {
  @DynamicPropertySource
  static void db(DynamicPropertyRegistry r) {
    PostgresFixture.configure(r);
  }

  @Value("${local.server.port}")
  int port;

  @Autowired JdbcTemplate jdbc;

  @Test
  void untrustedRemoteCannotSelectItsIpBucketThroughForwardedHeaders() throws Exception {
    jdbc.update("delete from identity.rate_limit_buckets");
    var b = new ApiBrowser(port, "127.0.0.1");
    b.refresh();
    for (int i = 0; i < 2; i++) {
      var response =
          b.http.send(
              HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                  .header("X-CSRF-TOKEN", b.csrf)
                  .header("Content-Type", "application/x-www-form-urlencoded")
                  .header("X-Forwarded-For", "203.0.113." + (i + 1))
                  .POST(
                      HttpRequest.BodyPublishers.ofString(
                          "email="
                              + UUID.randomUUID()
                              + "@example.test&password=Wrong-Password-2026"))
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(response.statusCode()).isEqualTo(401);
    }
    var mac = javax.crypto.Mac.getInstance("HmacSHA256");
    mac.init(
        new javax.crypto.spec.SecretKeySpec(
            HexFormat.of().parseHex("11".repeat(32)), "HmacSHA256"));
    String key =
        "LOGIN_IP_"
            + HexFormat.of()
                .formatHex(
                    mac.doFinal("127.0.0.1".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    assertThat(
            jdbc.queryForObject(
                "select attempts from identity.rate_limit_buckets where bucket_key=?",
                Integer.class,
                key))
        .isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from identity.rate_limit_buckets where bucket_key like 'LOGIN_IP_%'",
                Integer.class))
        .isEqualTo(1);
  }
}
