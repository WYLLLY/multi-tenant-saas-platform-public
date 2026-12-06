package com.acme.saas.projects;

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
@RequestMapping("/api/v1/organizations/{org}/projects")
public class ProjectController {
  public record NewProject(
      @NotBlank @Size(max = 200) String name, @Size(max = 10000) String description) {}

  public record EditProject(
      @Size(min = 1, max = 200) String name,
      @Size(max = 10000) String description,
      @NotNull @PositiveOrZero Long expectedVersion) {}

  public record ProjectVersion(@NotNull @PositiveOrZero Long expectedVersion) {}

  private final ProjectService projects;

  public ProjectController(ProjectService projects) {
    this.projects = projects;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<ProjectService.ProjectView> createProject(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @Valid @RequestBody NewProject body) {
    var p = projects.create(actor.userId(), org, body.name(), body.description());
    return ResponseEntity.created(
            URI.create("/api/v1/organizations/" + org + "/projects/" + p.id()))
        .body(p);
  }

  @GetMapping
  public Page<ProjectService.ProjectView> listProjects(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @RequestParam(defaultValue = "false") boolean includeArchived,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "name") String sort,
      @RequestParam(defaultValue = "asc") String direction,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
    return projects.list(actor.userId(), org, includeArchived, q, sort, direction, page, size);
  }

  @GetMapping("/{project}")
  public ProjectService.ProjectView getProject(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project) {
    return projects.get(actor.userId(), org, project);
  }

  @PatchMapping("/{project}")
  public ProjectService.ProjectView editProject(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @Valid @RequestBody EditProject body) {
    return projects.edit(
        actor.userId(), org, project, body.name(), body.description(), body.expectedVersion());
  }

  @PostMapping("/{project}/archive")
  public ProjectService.ProjectView archiveProject(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @Valid @RequestBody ProjectVersion body) {
    return projects.archive(actor.userId(), org, project, body.expectedVersion(), true);
  }

  @PostMapping("/{project}/restore")
  public ProjectService.ProjectView restoreProject(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @Valid @RequestBody ProjectVersion body) {
    return projects.archive(actor.userId(), org, project, body.expectedVersion(), false);
  }

  @GetMapping("/{project}/collaborators")
  public Page<ProjectService.CollaboratorView> listCollaborators(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
    return projects.collaborators(actor.userId(), org, project, page, size);
  }

  @PutMapping("/{project}/collaborators/{user}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void addCollaborator(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @PathVariable UUID user) {
    projects.add(actor.userId(), org, project, user);
  }

  @DeleteMapping("/{project}/collaborators/{user}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeCollaborator(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @PathVariable UUID user) {
    projects.remove(actor.userId(), org, project, user);
  }
}
