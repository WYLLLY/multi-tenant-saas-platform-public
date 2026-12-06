# Architecture and decisions

The application is a Java21/Spring Boot modular monolith. Concrete constructor-injected services expose bounded use cases; repositories remain internal. ArchUnit rejects module cycles and external persistence access. HTTP DTOs, version checks and explicit transactions keep authorization and data access reviewable. There are no Service/ServiceImpl pairs, generic repository frameworks, command buses or speculative ports. PostgreSQL is the only stateful dependency beyond SMTP; no broker, Redis, microservices or Kubernetes.

JPA and JdbcTemplate share the tenant transaction/connection. Tenant context is transaction-local, parameterized and server-established. Ordinary work holds organization SHARE; access, ownership and project lifecycle changes acquire UPDATE immediately. Rights are reread after waits. RLS is the organization boundary, while Java enforces project visibility and roles. Database constraints enforce tenant-composite references and collaborator-bound assignment. The membership primary key is immediate; only the owner FK is initially deferred with NO ACTION.

Cookie sessions use Spring Session JDBC plus an independent authorization registry. Argon2 verification occurs outside the user lock, then the exact hash/epoch/security flags are revalidated under the same lock as reset before a new grant commits. Registry validation prevents late session persistence or delayed cookies from reviving authorization. Passwords and tokens never enter browser storage.

Emails use a small encrypted transactional outbox. Claims and fenced completion are SQL transactions; SMTP runs outside them. Retries, expiry and payload erasure are bounded. SMTP acceptance can be duplicated after a crash; it is not proof of receipt. One active encryption key is an intentional scope limit.

The five product areas are account access/onboarding, overview, projects, project/task workspace and organization settings/people/activity. `/` opens the real workspace/access flow. `/status` preserves the diagnostic readiness UI. React Query keys include actor/tenant/resource/filters; identity transitions cancel and remove previous actor data. Tenant changes use cancellation and keyed editor state. Native controls/dialogs, explicit409 reload and text rendering keep the frontend small.

Production delivery uses one same-origin TLS Nginx proxy, Java, PostgreSQL and external SMTP. A dedicated migration process owns Flyway changes; runtime receives no migration or recovery credentials. All eight migrations remain unchanged in M4. Internal management port9090 is not published. Recovery is a separate administrator CLI/process and cannot be called through HTTP.

## Relational map

```mermaid
erDiagram
 USERS ||--o{ AUTH_SESSIONS : authorizes
 USERS ||--o{ TOKENS : consumes
 USERS ||--o{ MEMBERSHIPS : joins
 ORGANIZATIONS ||--|{ MEMBERSHIPS : contains
 ORGANIZATIONS ||--o{ PROJECTS : contains
 PROJECTS ||--o{ PROJECT_MEMBERS : shares
 MEMBERSHIPS ||--o{ PROJECT_MEMBERS : permits
 PROJECTS ||--o{ TASKS : contains
 PROJECT_MEMBERS ||--o{ TASKS : assigns
 ORGANIZATIONS ||--o{ AUDIT_EVENTS : records
 EMAIL_OUTBOX {
   uuid reference_id
   uuid generation
   string state
   uuid lease_id
   bytes encrypted_payload
 }
```

Every project/member/task relation includes organization scope in its immediate composite FK. The task assignee is nullable; a non-null value references the project's actual collaboration key. Owner is derived from organizations.owner_user_id, never stored as a membership role. Tokens/outbox references are technical generation identifiers, not a generic cross-module event system.
