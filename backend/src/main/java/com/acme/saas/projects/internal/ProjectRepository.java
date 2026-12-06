package com.acme.saas.projects.internal;

import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class ProjectRepository {
  private final EntityManager em;

  public ProjectRepository(EntityManager em) {
    this.em = em;
  }

  public void create(Project project) {
    em.persist(project);
    em.flush();
  }

  public Project get(UUID org, UUID project) {
    return em.createQuery(
            "select p from Project p where p.organizationId=:org and p.id=:project", Project.class)
        .setParameter("org", org)
        .setParameter("project", project)
        .getSingleResult();
  }

  public void flush() {
    em.flush();
  }
}
