package com.acme.saas.organizations;

import com.acme.saas.identity.*;
import com.acme.saas.platform.web.Page;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class InvitationController {
  public record NewInvitation(
      @NotBlank @Email @Size(max = 254) String email,
      @NotNull @Pattern(regexp = "ADMIN|MEMBER") String role) {}

  public record Acceptance(@NotBlank @Size(max = 128) String token) {}

  private final InvitationService invites;
  private final PersistentRateLimiter limiter;

  public InvitationController(InvitationService invites, PersistentRateLimiter limiter) {
    this.invites = invites;
    this.limiter = limiter;
  }

  @ResponseStatus(HttpStatus.CREATED)
  @PostMapping("/organizations/{org}/invitations")
  public ResponseEntity<InvitationService.InvitationView> createInvitation(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @Valid @RequestBody NewInvitation body,
      HttpServletRequest request) {
    invites.authorizeCreate(actor.userId(), org, body.role());
    limiter.account("INVITE", IdentityService.normalize(body.email()), request.getRemoteAddr());
    var result = invites.create(actor.userId(), org, body.email(), body.role());
    return ResponseEntity.created(
            URI.create("/api/v1/organizations/" + org + "/invitations/" + result.id()))
        .body(result);
  }

  @GetMapping("/organizations/{org}/invitations")
  public Page<InvitationService.InvitationView> listInvitations(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
    return invites.list(actor.userId(), org, page, size);
  }

  @PostMapping("/organizations/{org}/invitations/{id}/resend")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void resendInvitation(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID id,
      HttpServletRequest request) {
    String email = invites.recipient(actor.userId(), org, id);
    limiter.account("INVITE", email, request.getRemoteAddr());
    invites.resend(actor.userId(), org, id);
  }

  @DeleteMapping("/organizations/{org}/invitations/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void revokeInvitation(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID id) {
    invites.revoke(actor.userId(), org, id);
  }

  @PostMapping("/invitations/accept")
  public InvitationService.Accepted acceptInvitation(
      @AuthenticationPrincipal AuthenticatedUser actor, @Valid @RequestBody Acceptance body) {
    return invites.accept(actor.userId(), body.token());
  }
}
