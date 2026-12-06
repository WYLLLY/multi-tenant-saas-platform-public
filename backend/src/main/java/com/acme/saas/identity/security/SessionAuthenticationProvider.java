package com.acme.saas.identity.security;

import com.acme.saas.identity.IdentityService;
import com.acme.saas.identity.PersistentRateLimiter;
import com.acme.saas.platform.web.ApiFailure;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Component;

@Component
public class SessionAuthenticationProvider implements AuthenticationProvider {
  private final IdentityService identity;
  private final PersistentRateLimiter limiter;

  public SessionAuthenticationProvider(IdentityService identity, PersistentRateLimiter limiter) {
    this.identity = identity;
    this.limiter = limiter;
  }

  @Override
  public Authentication authenticate(Authentication authentication) {
    String email = authentication.getName();
    String ip =
        authentication.getDetails() instanceof WebAuthenticationDetails details
            ? details.getRemoteAddress()
            : "unknown";
    try {
      limiter.login(IdentityService.normalize(email), ip);
      var principal = identity.authenticate(email, (String) authentication.getCredentials());
      return UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
    } catch (ApiFailure failure) {
      throw new AuthenticationServiceException(failure.code(), failure);
    } catch (DataAccessException failure) {
      throw new AuthenticationServiceException("AUTHENTICATION_UNAVAILABLE");
    }
  }

  @Override
  public boolean supports(Class<?> type) {
    return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
  }
}
