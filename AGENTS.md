# Project 4 — Multi-Tenant SaaS Platform

## Scope and source of truth

These instructions apply to this entire repository. Read [the technical plan](docs/technical-plan.md) before project work and the complete requested milestone before implementation. The plan defines architecture and acceptance criteria; these instructions define the working process. Surface conflicts instead of silently changing the architecture.

Creating these instructions and Skills does not approve implementation. Start application work only after the user explicitly approves the plan and requests a milestone. Implement exactly that milestone, including its planned frontend slice. M2.A–M2.F are internal increments, not additional milestones or independent merges. Stop at the requested milestone; passing checks does not authorize the next milestone, a merge, or a deployment.

At setup time this directory contains a plan, not an application or Git repository. Inspect the actual state on every task; do not assume wrappers, services, tests, remotes, CI or previous verification exist. Do not initialize Git, infrastructure or application scaffolding during an instructions-only task.

## Architecture and implementation style

- Java 21, Spring Boot 4.1.x, Spring Security, JPA/Hibernate, PostgreSQL 18, Flyway; React/TypeScript/Vite/Tailwind. Pin compatible patch versions in M1 and use the Spring Boot BOM.
- Modular monolith, concrete application services and constructor injection. No systematic Service/ServiceImpl pairs, generic repositories, command buses or speculative ports/adapters. Keep repositories internal and enforce module boundaries with ArchUnit.
- DTOs at HTTP boundaries; never expose JPA entities. Inject standard Clock for time. Flyway owns schema changes; Hibernate validates only. Do not edit already-applied migrations.
- No Kafka, Redis, microservices, Kubernetes, JWT replacement, real-time UI or new product scope without an authorized plan change.
- Keep the five-screen frontend small, accessible and connected to real Java APIs. English UI and engineering reports; French conversation by default. Preserve the French technical plan.

## Mandatory TDD and evidence

For every milestone and internal increment: acceptance criteria → test matrix → tests first → meaningful behavioral Red → minimum Green → Refactor. Capture the focused Red command and failure before application changes. Compilation, missing imports, Docker or DB setup failures are not behavioral Red. A minimal test runner/bootstrap is recorded separately, not presented as feature evidence.

Use disposable real PostgreSQL for constraints, grants, RLS, sessions, transactions, locks, concurrency and outbox persistence. Mockito is appropriate for external boundaries, not database guarantees. Use barriers and observable lock waits, not sleeps as scheduling proof. Tests involving app_web connect directly as that role; fixture administration uses separate credentials.

Run the complete repository-configured regression suite at milestone completion and after corrective changes, plus relevant targeted checks. Never weaken assertions, delete tests, disable controls or silently skip checks to obtain PASS. Missing or invalid Red evidence cannot be reconstructed from final green results.

Record durable implementation evidence under `docs/verification/` once implementation is authorized: test matrix, Red/Green/Refactor commands and outcomes, full regression results, environment, commit reference when available, and limitations. Do not store secrets or rely solely on temporary logs.

Report PASS / FAIL / SKIPPED per check, with passed, failed, errored and skipped counts separately. Explain unavailable infrastructure and not-applicable categories. A failed or skipped required gate prevents declaring the milestone verified.

Discover commands from wrappers, manifests, scripts and CI. After M1, Maven verification, frontend lint/typecheck/tests/build, PostgreSQL checks and Playwright must agree with repository configuration. Do not invent package scripts or report unexecuted commands as successful. Do not import Python/Ruff/Alembic workflows from other projects.

## Security and consistency guardrails

- The server establishes actor and tenant context on the same transaction/connection as JPA. Never trust a URL, header, body, frontend control or cached role as authorization. Read plan §§3–4 and §9 for RLS, grants and ownership changes.
- RLS is a tenant boundary; Java enforces project visibility and RBAC. Include lists, aggregates, errors and caches in isolation tests. Keep OSIV and Hibernate shared/query caches off.
- FOR SHARE requires an UPDATE grant and the UPDATE policy as well as SELECT. Lock only the intended organization through explicit SQL, use READ WRITE transactions and re-read permissions after locking. Protect immutable columns in grants and ORM mappings.
- Owner is derived from organizations.owner_user_id. The referenced membership key is immediate; only fk_org_owner is deferred. Preserve NO ACTION, the organization lock and commit-time tests.
- Login must revalidate the exact verified hash, securityVersion and security flags under the same user lock used by reset before creating its session grant. Never attach a newly read epoch to credentials verified against an older hash. Read plan §§5.2 and 9.3 before any authentication change.
- Keep cookie sessions, CSRF, principal/session binding, revocation and absolute expiry. Do not log cookies, credentials, tokens, hashes, email payloads or encryption keys.
- Outbox and token/business changes are atomic. SMTP is outside SQL transactions. Preserve bounded retries, token expiry, lease fencing, encrypted payload cleanup and duplicate-delivery limitations.
- Restoration remains closed until sessions/tokens/emails and credentials are invalidated and ownership/ACLs reconciled as specified by the runbook. A backup is not proof of current permissions.

## Skill routing

Repository Skills are scoped to this project in `.agents/skills/`:

| Skill | When to use |
|---|---|
| [saas-milestone](.agents/skills/saas-milestone/SKILL.md) | Implement or verify exactly one authorized Project 4 milestone |
| [tenant-isolation-review](.agents/skills/tenant-isolation-review/SKILL.md) | Review tenant context, RBAC, grants/RLS, ownership or concurrent access changes |
| [identity-session-review](.agents/skills/identity-session-review/SKILL.md) | Review credentials, login/reset, sessions, CSRF or identity tokens |
| [email-recovery-review](.agents/skills/email-recovery-review/SKILL.md) | Review outbox, invitations delivery, lease/retry behavior or restoration |

Reuse installed user-level `git-workflow` for Git/PR operations and `adversarial-review` for independent implemented-milestone reviews when relevant. Do not duplicate these Skills or apply the Payment & Ledger-specific `implement-milestone` to this Java project. Apply repository commands and this project's plan when using generic review guidance.

These Skills do not automatically authorize another agent or an external action. Use an independent reviewer when authorized; self-review cannot be labeled independent. Prefer a single scoped review covering relevant specialist concerns over multiple redundant reviews.

## Git, review and handoff

Once Git exists, inspect status, branch, diffs and relevant remote/PR state before changes. Preserve unexplained changes as user-owned. Stage task-owned paths only. Never reset, clean, stash away or force-push others' work.

Use the milestone branches from the plan, Conventional Commits and one PR per milestone. Never develop directly on main, approve your own PR, bypass required checks or merge without explicit user approval. Repository inspection and local fixes do not require repeated permission requests within an authorized task.

Independent review must cover the final revision and relevant acceptance criteria. Report findings with severity, location, concrete interleaving/trigger, impact, missing coverage and required regression. Fix confirmed findings only within authorized scope, rerun checks and obtain follow-up review for material corrections.

Handoff includes scope, changed files, migrations, behavioral guarantees, TDD evidence, exact validation results, limitations, and branch/commit/PR/CI state when those exist. Never infer GitHub, deployment or runtime success from a document or an earlier run.
