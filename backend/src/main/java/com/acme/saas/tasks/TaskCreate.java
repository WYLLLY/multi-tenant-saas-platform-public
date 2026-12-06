package com.acme.saas.tasks;

import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.UUID;

public record TaskCreate(
    @NotBlank @Size(max = 200) String title,
    @Size(max = 10000) String description,
    TaskStatus status,
    TaskPriority priority,
    LocalDate dueDate,
    UUID assigneeUserId) {}
