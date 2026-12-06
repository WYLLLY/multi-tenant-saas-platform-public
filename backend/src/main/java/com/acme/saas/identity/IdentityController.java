package com.acme.saas.identity;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class IdentityController {
  public record CsrfView(String headerName, String token) {}

  private final IdentityService identity;

  public IdentityController(IdentityService identity) {
    this.identity = identity;
  }

  @GetMapping("/auth/csrf")
  public CsrfView csrf(@io.swagger.v3.oas.annotations.Parameter(hidden = true) CsrfToken token) {
    return new CsrfView(token.getHeaderName(), token.getToken());
  }

  @GetMapping("/me")
  public IdentityService.UserView me(Authentication auth) {
    return identity.user(((AuthenticatedUser) auth.getPrincipal()).userId());
  }

  @org.springframework.web.bind.annotation.ResponseStatus(
      org.springframework.http.HttpStatus.NO_CONTENT)
  @PostMapping("/auth/logout")
  public ResponseEntity<Void> logout(Authentication auth, HttpServletRequest request) {
    identity.logout((AuthenticatedUser) auth.getPrincipal());
    invalidate(request);
    return ResponseEntity.noContent().build();
  }

  @org.springframework.web.bind.annotation.ResponseStatus(
      org.springframework.http.HttpStatus.NO_CONTENT)
  @PostMapping("/auth/logout-all")
  public ResponseEntity<Void> logoutAll(Authentication auth, HttpServletRequest request) {
    identity.logoutAll((AuthenticatedUser) auth.getPrincipal());
    invalidate(request);
    return ResponseEntity.noContent().build();
  }

  private static void invalidate(HttpServletRequest request) {
    var session = request.getSession(false);
    if (session != null) session.invalidate();
    SecurityContextHolder.clearContext();
  }
}
