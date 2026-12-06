package com.acme.saas;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.*;
import java.net.http.*;
import java.time.Duration;
import tools.jackson.databind.json.JsonMapper;

final class ApiBrowser {
  static final JsonMapper JSON = JsonMapper.builder().build();
  final int port;
  final String host;
  final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
  final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
  String csrf;

  ApiBrowser(int port) {
    this(port, "localhost");
  }

  ApiBrowser(int port, String host) {
    this.port = port;
    this.host = host;
  }

  HttpResponse<String> request(String method, String path, String body, String contentType)
      throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://" + host + ":" + port + path))
            .timeout(Duration.ofSeconds(20));
    if (csrf != null) request.header("X-CSRF-TOKEN", csrf);
    if (contentType != null) request.header("Content-Type", contentType);
    return http.send(
        request
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  HttpResponse<String> json(String method, String path, Object body) throws Exception {
    return request(
        method,
        path,
        body == null ? null : JSON.writeValueAsString(body),
        body == null ? null : "application/json");
  }

  void refresh() throws Exception {
    var r = json("GET", "/api/v1/auth/csrf", null);
    assertThat(r.statusCode()).isEqualTo(200);
    csrf = JSON.readTree(r.body()).path("token").asText();
  }

  int login(String email, String password) throws Exception {
    refresh();
    var r =
        request(
            "POST",
            "/api/v1/auth/login",
            "email="
                + URLEncoder.encode(email, java.nio.charset.StandardCharsets.UTF_8)
                + "&password="
                + URLEncoder.encode(password, java.nio.charset.StandardCharsets.UTF_8),
            "application/x-www-form-urlencoded");
    refresh();
    return r.statusCode();
  }
}
