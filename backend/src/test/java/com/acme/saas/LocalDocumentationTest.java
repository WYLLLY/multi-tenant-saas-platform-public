package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "spring.profiles.active=local")
class LocalDocumentationTest {
  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    PostgresFixture.configure(registry);
  }

  @Value("${local.server.port}")
  int port;

  @Test
  void localOpenApiDocumentsCurrentMilestoneAndMatchesGeneratedContract() throws Exception {
    var response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs"))
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body())
        .contains(
            "SaaS Platform API",
            "/api/v1/auth/login",
            "/api/v1/auth/register",
            "/api/v1/auth/csrf",
            "/api/v1/organizations",
            "/api/v1/invitations/accept")
        .contains(
            "/api/v1/organizations/{org}/projects",
            "/api/v1/organizations/{org}/projects/{project}/tasks",
            "/api/v1/organizations/{org}/dashboard");
    var schema = tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.body());
    assertThat(
            schema
                .at("/components/schemas/OrganizationView/properties/ownerUserId")
                .isMissingNode())
        .isFalse();
    assertThat(
            schema
                .at("/components/schemas/InvitationView/properties/deliveryState")
                .isMissingNode())
        .isFalse();
    assertThat(schema.at("/paths/~1api~1v1~1auth~1csrf/get/parameters").isMissingNode()).isTrue();
    assertThat(schema.at("/paths/~1api~1v1~1organizations/post/responses/201").isMissingNode())
        .isFalse();
    assertThat(schema.at("/paths/~1api~1v1~1me/get/security/0/cookieSession").isArray()).isTrue();
    assertThat(schema.at("/paths/~1api~1v1~1auth~1register/post/parameters/0/name").asText())
        .isEqualTo("X-CSRF-TOKEN");
    assertThat(schema.at("/components/schemas/TaskView/properties/dueDate/type").isArray())
        .isTrue();
    assertThat(schema.at("/components/schemas/TaskView/properties/assigneeUserId/type").isArray())
        .isTrue();
    assertThat(schema.at("/components/schemas/TaskPatch/properties/dueDatePresent").isMissingNode())
        .isTrue();
    assertThat(
            schema.at("/components/schemas/TaskPatch/properties/assigneePresent").isMissingNode())
        .isTrue();
    assertThat(schema.at("/paths/~1api~1v1~1auth~1register/post/responses/413").isMissingNode())
        .isFalse();
    assertThat(schema.at("/info/description").asText()).contains("64 KiB");
    ((tools.jackson.databind.node.ObjectNode) schema).remove("servers");
    java.nio.file.Files.createDirectories(java.nio.file.Path.of("target"));
    java.nio.file.Files.writeString(
        java.nio.file.Path.of("target/openapi-generated.json"), schema.toPrettyString() + "\n");
    if (!Boolean.getBoolean("api.contract.update")) {
      var committed =
          tools.jackson.databind.json.JsonMapper.builder()
              .build()
              .readTree(
                  java.nio.file.Files.readString(java.nio.file.Path.of("../docs/openapi.json")));
      assertThat(schema).isEqualTo(committed);
    }
  }
}
