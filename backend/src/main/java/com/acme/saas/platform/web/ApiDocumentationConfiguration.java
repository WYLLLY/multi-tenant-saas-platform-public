package com.acme.saas.platform.web;

import io.swagger.v3.oas.models.*;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.*;
import io.swagger.v3.oas.models.security.*;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods = false)
public class ApiDocumentationConfiguration {
  @Bean
  OpenAPI applicationApi() {
    var schema =
        new ObjectSchema()
            .addProperty("email", new StringSchema().format("email"))
            .addProperty("password", new StringSchema().format("password").maxLength(128));
    schema.addRequiredItem("email");
    schema.addRequiredItem("password");
    var responses = new ApiResponses();
    for (String code : java.util.List.of("200", "401", "403", "429", "503"))
      responses.addApiResponse(
          code,
          new ApiResponse()
              .description(
                  switch (code) {
                    case "200" ->
                        "Authenticated; fresh cookie and registry. Refresh CSRF before the next mutation.";
                    case "401" -> "Invalid credentials";
                    case "403" -> "CSRF or Origin rejected";
                    case "429" -> "Persistent account/IP limit";
                    default -> "Authentication unavailable";
                  }));
    var login =
        new Operation()
            .operationId("login")
            .summary("Authenticate with a cookie session")
            .description(
                "Form encoding; CSRF required, including before login. No bearer tokens. Credentials are revalidated under the account lock before registry commit.")
            .requestBody(
                new RequestBody()
                    .required(true)
                    .content(
                        new Content()
                            .addMediaType(
                                "application/x-www-form-urlencoded",
                                new MediaType().schema(schema))))
            .responses(responses);
    return new OpenAPI()
        .info(
            new Info()
                .title("SaaS Platform API")
                .version("v1")
                .description(
                    "M4 identity, organizations, projects and tasks. Cookie sessions; obtain X-CSRF-TOKEN from GET /api/v1/auth/csrf before mutations and refresh after login/logout. Tenant identifiers never authorize access. Pagination defaults to 25, maximum 100. JSON and form request bodies are bounded at 64 KiB. No automatic mutation retries."))
        .components(
            new Components()
                .addSecuritySchemes(
                    "cookieSession",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.COOKIE)
                        .name("__Host-SESSION")
                        .description(
                            "Secure HttpOnly SameSite=Lax Path=/; distinct cookie in HTTP local profile.")))
        .path("/api/v1/auth/login", new PathItem().post(login));
  }

  @Bean
  org.springdoc.core.customizers.OpenApiCustomizer securityContracts() {
    return api -> {
      var problem =
          new ObjectSchema()
              .addProperty("type", new StringSchema().format("uri"))
              .addProperty("title", new StringSchema())
              .addProperty("status", new IntegerSchema())
              .addProperty("code", new StringSchema())
              .addProperty("requestId", new StringSchema())
              .addProperty("errors", new MapSchema().additionalProperties(new StringSchema()));
      api.getComponents().addSchemas("ApiProblem", problem);
      var publicPaths =
          java.util.Set.of(
              "/api/v1/auth/csrf",
              "/api/v1/auth/login",
              "/api/v1/auth/register",
              "/api/v1/auth/verify-email",
              "/api/v1/auth/resend-verification",
              "/api/v1/auth/forgot-password",
              "/api/v1/auth/reset-password");
      api.getComponents()
          .getSchemas()
          .forEach(
              (name, schema) -> {
                if (name.endsWith("View") || name.startsWith("Page") || name.equals("Accepted"))
                  schema.setRequired(new java.util.ArrayList<>(schema.getProperties().keySet()));
              });
      for (String name : java.util.List.of("NewInvitation", "RoleChange", "InvitationView")) {
        Schema<?> dto = api.getComponents().getSchemas().get(name);
        var role = new StringSchema();
        role.setEnum(java.util.List.of("ADMIN", "MEMBER"));
        dto.addProperty("role", role);
      }
      Schema<?> audit = api.getComponents().getSchemas().get("AuditEventView");
      audit
          .getProperties()
          .get("targetId")
          .setTypes(new java.util.LinkedHashSet<>(java.util.List.of("string", "null")));
      for (String name : java.util.List.of("TaskView", "TaskCreate", "TaskPatch")) {
        Schema<?> task = api.getComponents().getSchemas().get(name);
        for (String field : java.util.List.of("dueDate", "assigneeUserId"))
          task.getProperties()
              .get(field)
              .setTypes(new java.util.LinkedHashSet<>(java.util.List.of("string", "null")));
      }
      for (String name :
          java.util.List.of(
              "Registration",
              "EmailRequest",
              "TokenRequest",
              "NewOrganization",
              "Rename",
              "RoleChange",
              "Transfer",
              "NewInvitation",
              "Acceptance",
              "NewProject",
              "EditProject",
              "ProjectVersion",
              "TaskCreate",
              "TaskPatch",
              "TaskVersion"))
        api.getComponents().getSchemas().get(name).setAdditionalProperties(false);
      api.getPaths()
          .forEach(
              (path, item) ->
                  item.readOperationsMap()
                      .forEach(
                          (method, operation) -> {
                            if (!publicPaths.contains(path))
                              operation.addSecurityItem(
                                  new SecurityRequirement().addList("cookieSession"));
                            if (method != PathItem.HttpMethod.GET
                                && method != PathItem.HttpMethod.HEAD
                                && method != PathItem.HttpMethod.OPTIONS)
                              operation.addParametersItem(
                                  new io.swagger.v3.oas.models.parameters.Parameter()
                                      .in("header")
                                      .name("X-CSRF-TOKEN")
                                      .required(true)
                                      .description(
                                          "Session-bound masked token; refresh after identity changes. Never automatically replay a failed mutation.")
                                      .schema(new StringSchema()));
                            for (String code :
                                java.util.List.of(
                                    "400", "401", "403", "404", "409", "413", "429", "503"))
                              operation
                                  .getResponses()
                                  .putIfAbsent(
                                      code,
                                      new ApiResponse()
                                          .description(
                                              "Sanitized problem; stable code and server request ID.")
                                          .content(
                                              new Content()
                                                  .addMediaType(
                                                      "application/problem+json",
                                                      new MediaType()
                                                          .schema(
                                                              new Schema<>()
                                                                  .$ref(
                                                                      "#/components/schemas/ApiProblem")))));
                          }));
    };
  }
}
