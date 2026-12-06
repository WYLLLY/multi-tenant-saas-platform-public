package com.acme.saas.platform.web;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Covers session-repository failures that occur before Spring MVC or authentication filters. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class DatabaseFailureFilter extends OncePerRequestFilter {
  private final ProblemResponses problems;

  public DatabaseFailureFilter(ProblemResponses problems) {
    this.problems = problems;
  }

  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    try {
      chain.doFilter(request, response);
    } catch (Exception failure) {
      Throwable cause = failure;
      while (cause != null
          && !(cause instanceof org.springframework.dao.DataAccessException)
          && !(cause instanceof org.springframework.transaction.CannotCreateTransactionException))
        cause = cause.getCause();
      if (cause == null || response.isCommitted()) {
        if (failure instanceof IOException io) throw io;
        if (failure instanceof ServletException servlet) throw servlet;
        if (failure instanceof RuntimeException runtime) throw runtime;
        throw new ServletException(failure);
      }
      response.resetBuffer();
      problems.write(request, response, HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_UNAVAILABLE");
    }
  }
}
