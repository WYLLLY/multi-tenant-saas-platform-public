package com.acme.saas.tasks;

import com.fasterxml.jackson.annotation.*;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.UUID;

/** Presence matters for nullable PATCH fields; omitted values retain their current value. */
public class TaskPatch {
  @JsonProperty @NotNull @PositiveOrZero private Long expectedVersion;

  @JsonProperty
  @Size(min = 1, max = 200)
  private String title;

  @JsonProperty
  @Size(max = 10000)
  private String description;

  @JsonProperty private TaskStatus status;
  @JsonProperty private TaskPriority priority;
  @JsonProperty private LocalDate dueDate;
  @JsonProperty private UUID assigneeUserId;
  @JsonIgnore private boolean dueDatePresent;
  @JsonIgnore private boolean assigneePresent;

  public void setExpectedVersion(Long value) {
    expectedVersion = value;
  }

  @JsonSetter(nulls = Nulls.FAIL)
  public void setTitle(String value) {
    title = value;
  }

  @JsonSetter(nulls = Nulls.FAIL)
  public void setDescription(String value) {
    description = value;
  }

  @JsonSetter(nulls = Nulls.FAIL)
  public void setStatus(TaskStatus value) {
    status = value;
  }

  @JsonSetter(nulls = Nulls.FAIL)
  public void setPriority(TaskPriority value) {
    priority = value;
  }

  @JsonSetter("dueDate")
  public void setDueDate(LocalDate value) {
    dueDate = value;
    dueDatePresent = true;
  }

  @JsonSetter("assigneeUserId")
  public void setAssigneeUserId(UUID value) {
    assigneeUserId = value;
    assigneePresent = true;
  }

  public Long expectedVersion() {
    return expectedVersion;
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

  public boolean hasDueDate() {
    return dueDatePresent;
  }

  public boolean hasAssignee() {
    return assigneePresent;
  }

  public boolean hasChanges() {
    return title != null
        || description != null
        || status != null
        || priority != null
        || dueDatePresent
        || assigneePresent;
  }
}
