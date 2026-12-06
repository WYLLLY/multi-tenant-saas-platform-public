package com.acme.saas.tasks.internal;

import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class TaskRepository {
  private final EntityManager em;

  public TaskRepository(EntityManager em) {
    this.em = em;
  }

  public Task find(UUID org, UUID project, UUID id) {
    var rows =
        em.createQuery(
                "select t from Task t where t.organizationId=:org and t.projectId=:project and t.id=:id",
                Task.class)
            .setParameter("org", org)
            .setParameter("project", project)
            .setParameter("id", id)
            .getResultList();
    return rows.isEmpty() ? null : rows.getFirst();
  }

  public void create(Task task) {
    em.persist(task);
    em.flush();
  }

  public void flush() {
    em.flush();
  }
}
