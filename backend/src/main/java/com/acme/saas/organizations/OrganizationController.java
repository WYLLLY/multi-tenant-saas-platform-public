package com.acme.saas.organizations;

import com.acme.saas.audit.AuditService;
import com.acme.saas.identity.AuthenticatedUser;
import com.acme.saas.platform.web.Page;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class OrganizationController {
  public record NewOrganization(@NotBlank @Size(max = 200) String name) {}

  public record Rename(
      @NotBlank @Size(max = 200) String name, @NotNull @PositiveOrZero Long expectedVersion) {}

  private final OrganizationService organizations;

  public OrganizationController(OrganizationService organizations) {
    this.organizations = organizations;
  }

  @ResponseStatus(HttpStatus.CREATED)
  @PostMapping("/organizations")
  public ResponseEntity<OrganizationService.OrganizationView> createOrganization(
      @AuthenticationPrincipal AuthenticatedUser actor, @Valid @RequestBody NewOrganization body) {
    var result = organizations.create(actor.userId(), body.name());
    return ResponseEntity.created(URI.create("/api/v1/organizations/" + result.id())).body(result);
  }

  @GetMapping("/me/organizations")
  public Page<OrganizationService.OrganizationView> listOrganizations(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
    return organizations.discover(actor.userId(), page, size);
  }

  @GetMapping("/organizations/{org}")
  public OrganizationService.OrganizationView getOrganization(
      @AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID org) {
    return organizations.get(actor.userId(), org);
  }

  @PatchMapping("/organizations/{org}")
  public OrganizationService.OrganizationView renameOrganization(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @Valid @RequestBody Rename body) {
    return organizations.rename(actor.userId(), org, body.name(), body.expectedVersion());
  }

  @GetMapping("/organizations/{org}/members")
  public Page<OrganizationService.MemberView> listMembers(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
    return organizations.members(actor.userId(), org, page, size);
  }

  @GetMapping("/organizations/{org}/audit-events")
  public Page<AuditService.AuditEventView> listAuditEvents(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
    return organizations.events(actor.userId(), org, page, size);
  }

  public record RoleChange(@NotNull @Pattern(regexp = "ADMIN|MEMBER") String role) {}

  public record Transfer(@NotNull UUID userId, @NotNull @PositiveOrZero Long expectedVersion) {}

  @PatchMapping("/organizations/{org}/members/{target}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void changeMemberRole(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID target,
      @Valid @RequestBody RoleChange body) {
    organizations.role(actor.userId(), org, target, body.role());
  }

  @DeleteMapping("/organizations/{org}/members/{target}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeMember(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID target) {
    organizations.remove(actor.userId(), org, target);
  }

  @PostMapping("/organizations/{org}/leave")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void leaveOrganization(
      @AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID org) {
    organizations.leave(actor.userId(), org);
  }

  @PostMapping("/organizations/{org}/ownership-transfer")
  public OrganizationService.OrganizationView transferOwnership(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @Valid @RequestBody Transfer body) {
    return organizations.transfer(actor.userId(), org, body.userId(), body.expectedVersion());
  }
}
