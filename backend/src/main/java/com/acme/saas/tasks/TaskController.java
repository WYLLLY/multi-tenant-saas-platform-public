package com.acme.saas.tasks;

import com.acme.saas.identity.AuthenticatedUser;
import com.acme.saas.platform.web.Page;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/organizations/{org}/projects/{project}/tasks")
public class TaskController {
  public record TaskVersion(@NotNull @PositiveOrZero Long expectedVersion) {}

  private final TaskService tasks;

  public TaskController(TaskService tasks) {
    this.tasks = tasks;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ResponseEntity<TaskService.TaskView> createTask(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @Valid @RequestBody TaskCreate body) {
    var task = tasks.create(actor.userId(), org, project, body);
    return ResponseEntity.created(
            URI.create(
                "/api/v1/organizations/" + org + "/projects/" + project + "/tasks/" + task.id()))
        .body(task);
  }

  @GetMapping
  public Page<TaskService.TaskView> listTasks(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @RequestParam(defaultValue = "false") boolean includeArchived,
      @RequestParam(required = false) TaskStatus status,
      @RequestParam(required = false) TaskPriority priority,
      @RequestParam(defaultValue = "false") boolean assignedToMe,
      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          LocalDate dueBefore,
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "createdAt") String sort,
      @RequestParam(defaultValue = "asc") String direction,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size) {
    return tasks.list(
        actor.userId(),
        org,
        project,
        includeArchived,
        status,
        priority,
        assignedToMe,
        dueBefore,
        q,
        sort,
        direction,
        page,
        size);
  }

  @GetMapping("/{task}")
  public TaskService.TaskView getTask(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @PathVariable UUID task) {
    return tasks.get(actor.userId(), org, project, task);
  }

  @PatchMapping("/{task}")
  public TaskService.TaskView editTask(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @PathVariable UUID task,
      @Valid @RequestBody TaskPatch body) {
    return tasks.edit(actor.userId(), org, project, task, body);
  }

  @PostMapping("/{task}/archive")
  public TaskService.TaskView archiveTask(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @PathVariable UUID task,
      @Valid @RequestBody TaskVersion body) {
    return tasks.archive(actor.userId(), org, project, task, body.expectedVersion(), true);
  }

  @PostMapping("/{task}/restore")
  public TaskService.TaskView restoreTask(
      @AuthenticationPrincipal AuthenticatedUser actor,
      @PathVariable UUID org,
      @PathVariable UUID project,
      @PathVariable UUID task,
      @Valid @RequestBody TaskVersion body) {
    return tasks.archive(actor.userId(), org, project, task, body.expectedVersion(), false);
  }
}
