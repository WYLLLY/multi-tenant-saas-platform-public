package com.acme.saas;

import static org.assertj.core.api.Assertions.*;

import com.acme.saas.platform.web.*;
import jakarta.servlet.ServletException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.transaction.CannotCreateTransactionException;

class DatabaseFailureFilterTest {
  @Test
  void sessionTransactionAcquisitionFailureIsSanitizedUnavailable() throws Exception {
    var request = new MockHttpServletRequest("GET", "/api/v1/me");
    request.setAttribute("requestId", "bounded-test-id");
    var response = new MockHttpServletResponse();
    var filter =
        new DatabaseFailureFilter(
            new ProblemResponses(tools.jackson.databind.json.JsonMapper.builder().build()));
    assertThatCode(
            () ->
                filter.doFilter(
                    request,
                    response,
                    (req, res) -> {
                      throw new ServletException(
                          new CannotCreateTransactionException(
                              "sensitive connection details",
                              new SQLTransientConnectionException("private database")));
                    }))
        .doesNotThrowAnyException();
    assertThat(response.getStatus()).isEqualTo(503);
    assertThat(response.getContentType()).contains("application/problem+json");
    assertThat(response.getContentAsString())
        .contains("DATABASE_UNAVAILABLE")
        .doesNotContain("sensitive", "private database");
  }

  @Test
  void unrelatedFailureIsNotMisreportedAsDatabaseOutage() {
    var failure = new IllegalStateException("programming failure");
    var response = new MockHttpServletResponse();
    assertThatThrownBy(
            () ->
                new DatabaseFailureFilter(
                        new ProblemResponses(
                            tools.jackson.databind.json.JsonMapper.builder().build()))
                    .doFilter(
                        new MockHttpServletRequest(),
                        response,
                        (req, res) -> {
                          throw failure;
                        }))
        .isSameAs(failure);
    assertThat(response.getContentAsByteArray()).isEmpty();
  }
}
