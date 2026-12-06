package com.acme.saas.organizations.internal;

import jakarta.persistence.*;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class OrganizationRepository {
  @PersistenceContext private EntityManager entityManager;

  public void create(Organization org) {
    entityManager.persist(org);
    entityManager.flush();
  }

  public Organization get(UUID organization) {
    return entityManager
        .createQuery("select o from Organization o where o.id=:organization", Organization.class)
        .setParameter("organization", organization)
        .getSingleResult();
  }

  public void flush() {
    entityManager.flush();
  }
}
