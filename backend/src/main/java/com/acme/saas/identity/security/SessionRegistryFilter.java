package com.acme.saas.identity.security;

import com.acme.saas.identity.AuthenticatedUser;
import com.acme.saas.identity.IdentityService;
import com.acme.saas.platform.web.ProblemResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

final class SessionRegistryFilter extends OncePerRequestFilter {
  private final IdentityService identity;
  private final ProblemResponses problems;

  SessionRegistryFilter(IdentityService identity, ProblemResponses problems) {
    this.identity = identity;
    this.problems = problems;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null) {
      try {
        if (!(authentication.isAuthenticated()
            && authentication.getPrincipal() instanceof AuthenticatedUser user
            && identity.validate(user))) {
          var session = request.getSession(false);
          if (session != null) session.invalidate();
          SecurityContextHolder.clearContext();
        }
      } catch (DataAccessException exception) {
        problems.write(
            request, response, HttpStatus.SERVICE_UNAVAILABLE, "AUTHENTICATION_UNAVAILABLE");
        return;
      }
    }
    chain.doFilter(request, response);
  }
}
