package com.acme.saas.dashboard;

import com.acme.saas.identity.AuthenticatedUser;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{org}/dashboard")
public class DashboardController {
  private final DashboardService dashboard;

  public DashboardController(DashboardService dashboard) {
    this.dashboard = dashboard;
  }

  @GetMapping
  public DashboardService.DashboardView getDashboard(
      @AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID org) {
    return dashboard.get(actor.userId(), org);
  }
}
