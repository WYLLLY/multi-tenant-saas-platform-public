package com.acme.saas.projects.internal;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "projects", schema = "app")
public class Project {
  @Id
  @Column(updatable = false)
  private UUID id;

  @Column(name = "organization_id", nullable = false, updatable = false)
  private UUID organizationId;

  @Column(nullable = false, length = 200)
  private String name;

  @Column(nullable = false, columnDefinition = "text")
  private String description;

  @Column(nullable = false)
  private boolean archived;

  @Version private long version;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected Project() {}

  public Project(UUID id, UUID organization, String name, String description, Instant now) {
    this.id = id;
    this.organizationId = organization;
    this.name = name;
    this.description = description;
    createdAt = now;
    updatedAt = now;
  }

  public UUID id() {
    return id;
  }

  public UUID organizationId() {
    return organizationId;
  }

  public String name() {
    return name;
  }

  public String description() {
    return description;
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

  public void edit(String name, String description, Instant now) {
    if (name != null) this.name = name;
    if (description != null) this.description = description;
    updatedAt = now;
  }

  public void archive(boolean value, Instant now) {
    archived = value;
    updatedAt = now;
  }
}
