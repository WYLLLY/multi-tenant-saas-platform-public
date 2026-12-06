package com.acme.saas.identity;

import java.io.Serializable;
import java.security.Principal;
import java.util.UUID;

public record AuthenticatedUser(UUID userId, UUID authSessionId, long securityVersion)
    implements Principal, Serializable {
  private static final long serialVersionUID = 1L;

  @Override
  public String getName() {
    return userId.toString();
  }
}
