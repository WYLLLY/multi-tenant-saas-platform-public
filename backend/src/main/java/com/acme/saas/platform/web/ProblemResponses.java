package com.acme.saas.platform.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class ProblemResponses {
  private final JsonMapper mapper;

  public ProblemResponses(JsonMapper mapper) {
    this.mapper = mapper;
  }

  public static ProblemDetail problem(HttpStatus status, String code, HttpServletRequest request) {
    var detail = ProblemDetail.forStatus(status);
    detail.setTitle(status.getReasonPhrase());
    detail.setProperty("code", code);
    detail.setProperty("requestId", request.getAttribute(RequestIdFilter.ATTRIBUTE));
    return detail;
  }

  public void write(
      HttpServletRequest request, HttpServletResponse response, HttpStatus status, String code)
      throws IOException {
    response.setStatus(status.value());
    response.setContentType("application/problem+json");
    response.setCharacterEncoding("UTF-8");
    mapper.writeValue(response.getOutputStream(), problem(status, code, request));
  }
}
