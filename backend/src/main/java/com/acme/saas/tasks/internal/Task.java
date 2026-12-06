package com.acme.saas.tasks.internal;

import com.acme.saas.tasks.*;
import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;

@Entity
@Table(name = "tasks", schema = "app")
public class Task {
  @Id
  @Column(updatable = false)
  private UUID id;

  @Column(name = "organization_id", nullable = false, updatable = false)
  private UUID organizationId;

  @Column(name = "project_id", nullable = false, updatable = false)
  private UUID projectId;

  @Column(nullable = false, length = 200)
  private String title;

  @Column(nullable = false, columnDefinition = "text")
  private String description;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 16)
  private TaskStatus status;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 6)
  private TaskPriority priority;

  @Column(name = "due_date")
  private LocalDate dueDate;

  @Column(name = "assignee_user_id")
  private UUID assigneeUserId;

  @Column(nullable = false)
  private boolean archived;

  @Version private long version;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected Task() {}

  public Task(
      UUID id,
      UUID org,
      UUID project,
      String title,
      String description,
      TaskStatus status,
      TaskPriority priority,
      LocalDate due,
      UUID assignee,
      Instant now) {
    this.id = id;
    organizationId = org;
    projectId = project;
    this.title = title;
    this.description = description;
    this.status = status;
    this.priority = priority;
    dueDate = due;
    assigneeUserId = assignee;
    createdAt = now;
    updatedAt = now;
  }

  public UUID id() {
    return id;
  }

  public UUID organizationId() {
    return organizationId;
  }

  public UUID projectId() {
    return projectId;
  }

  public String title() {
    return title;
  }

  public String description() {
    return description;
  }

  public TaskStatus status() {
    return status;
  }

  public TaskPriority priority() {
    return priority;
  }

  public LocalDate dueDate() {
    return dueDate;
  }

  public UUID assigneeUserId() {
    return assigneeUserId;
  }

  public boolean archived() {
    return archived;
  }

  public long version() {
    return version;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  public void edit(
      String title,
      String description,
      TaskStatus status,
      TaskPriority priority,
      LocalDate due,
      UUID assignee,
      Instant now) {
    this.title = title;
    this.description = description;
    this.status = status;
    this.priority = priority;
    dueDate = due;
    assigneeUserId = assignee;
    updatedAt = now;
  }

  public void archive(boolean value, Instant now) {
    archived = value;
    updatedAt = now;
  }
}
