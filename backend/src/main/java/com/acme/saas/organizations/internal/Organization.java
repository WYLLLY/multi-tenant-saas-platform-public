package com.acme.saas.organizations.internal;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "organizations", schema = "app")
public class Organization {
  @Id
  @Column(updatable = false)
  private UUID id;

  @Column(nullable = false, length = 200)
  private String name;

  @Column(name = "owner_user_id", nullable = false)
  private UUID ownerUserId;

  @Version private long version;

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected Organization() {}

  public Organization(UUID id, String name, UUID owner, Instant now) {
    this.id = id;
    this.name = name;
    this.ownerUserId = owner;
    this.updatedAt = now;
  }

  public UUID id() {
    return id;
  }

  public String name() {
    return name;
  }

  public UUID owner() {
    return ownerUserId;
  }

  public long version() {
    return version;
  }

  public void rename(String name, Instant now) {
    this.name = name;
    updatedAt = now;
  }

  public void transfer(UUID owner, Instant now) {
    ownerUserId = owner;
    updatedAt = now;
  }
}
