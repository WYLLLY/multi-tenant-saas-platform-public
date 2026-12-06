package com.acme.saas.identity.security;

import com.acme.saas.platform.web.ProblemResponses;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

final class OriginFilter extends OncePerRequestFilter {
  private final String origin;
  private final ProblemResponses problems;

  OriginFilter(String origin, ProblemResponses problems) {
    this.origin = origin.replaceAll("/$", "");
    this.problems = problems;
  }

  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    String supplied = request.getHeader("Origin");
    if (!Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod())
        && supplied != null
        && !origin.equals(supplied)) {
      problems.write(request, response, HttpStatus.FORBIDDEN, "ORIGIN_REJECTED");
      return;
    }
    chain.doFilter(request, response);
  }
}
