---
name: tenant-isolation-review
description: Review Project 4 tenant isolation, project RBAC, PostgreSQL grants and RLS, ownership constraints and concurrent access revocation.
---

# Tenant Isolation Review

Read repository-root AGENTS.md and docs/technical-plan.md sections 3–4 and 9. Scope to the requested revision/milestone. Stay read-only unless fixes were requested. A design review is not runtime evidence.

## Trace access

Follow principal, tenant input, transaction context, membership precheck, organization lock, authoritative re-read, repository and DTO. set_config must be parameterized, local to the same JPA/JDBC transaction. Missing/malformed actor or tenant fails closed. No EntityManager changes tenant.

Inspect details, lists, search, counts, dashboard, audit, native SQL, bulk writes and caches. Try foreign UUIDs, correct child/wrong parent and private projects in the same tenant. Ignore frontend controls as authorization evidence.

## PostgreSQL

- Connect directly as app_web, not owner/superuser followed by SET ROLE. Inspect grants, role membership and RLS catalog.
- FOR SHARE and FOR UPDATE require SELECT, UPDATE on at least one column and matching SELECT/UPDATE policies. Tenant-scoped UPDATE must permit Member locks; Java still denies administrative mutation.
- Discovery is SELECT-only without tenant; it cannot allow locked reads or writes. Avoid recursive organization/membership policies.
- Verify FORCE RLS, USING/WITH CHECK, actor requirements on all DML, composite FK targets and sanitized constraint failures. No runtime bypass or updates of immutable identity columns.
- Real Hibernate updates must respect column grants and immutable mappings. No accidental lock on joined, append-only or non-updatable tables; no read-only PostgreSQL locking transaction.

Apply the full plan section 9.1 SQL matrix: 42501, policy-filtered zero rows, 25006, NOWAIT 55P03, lock release and pool-size-one reset. SQL access does not prove HTTP permission.

## Ownership and races

Owner derives only from organizations.owner_user_id. Verify NOT NULL, immediate composite membership PK and fk_org_owner DEFERRABLE INITIALLY DEFERRED with NO ACTION. No global owner uniqueness, role counter, cascade or deferred referenced key. Test commit, not flush alone.

Trace SHARE work against exclusive membership/collaborator/project-lifecycle/property changes. Re-read permissions after waits, acquire strongest mode initially, keep stable lock order and network outside transactions. Test transfer/transfer, transfer/target-removal, transfer/departure, rollback and one user owning two organizations.

Check optimistic conflicts and atomic unassignment/access cleanup/audit. Concurrency tests use distinct app_web connections, barriers and observable waits, not scheduling sleeps.

## Output

Report PASS / FAIL / SKIPPED per guarantee and executed check. Findings need severity, location, concrete request/SQL interleaving, impact, coverage and required regression. Distinguish static inference from tests and state RLS's trusted-context limit. No shared-database probes or grant changes without authorization.
