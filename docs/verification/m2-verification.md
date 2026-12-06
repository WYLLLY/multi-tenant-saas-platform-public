# M2 verification — complete

Scope: M2.A–M2.F only, one PR on feature/m2-identity-organizations. The user authorized conditional green merges for M2 followed by M3. M4 is not authorized.

## Current executed results

| Gate | Status | Passed | Failed | Errored | Skipped |
|---|---|---:|---:|---:|---:|
| Maven complete regression + Spotless | PASS | 80 | 0 | 0 | 0 |
| Frontend behavioral tests | PASS | 8 | 0 | 0 | 0 |
| Frontend format/lint/TypeScript/build | PASS | 4 gates | 0 | 0 | 0 |
| Java OpenAPI snapshot + generated TypeScript consistency | PASS | 2 gates | 0 | 0 | 0 |
| Frontend and isolated generator npm audits | PASS | 2 gates, 0 advisories | 0 | 0 | 0 |
| Real Compose Playwright | PASS | 6 | 0 | 0 | 0 |
| Real proxy client isolation | PASS | 1 gate | 0 | 0 | 0 |
| Final runtime image vulnerability scans | PASS | 2 images, 0 HIGH/CRITICAL | 0 | 0 | 0 |
| Final Gitleaks/history and CI | PASS | history scan + 4 CI gates | 0 | 0 | 0 |
| Final independent review | APPROVE | complete scope + final delta | 0 blockers | 0 | 0 |

All required M2 gates passed before the user-authorized merge. Package-only builds with `-DskipTests` are packaging, not test evidence. Initial infrastructure/compile/selector errors are separated from behavioral Red in m2-tdd.md.

## Guarantees exercised

- Real app_web/app_mailer connections, fresh and populated-M1 upgrades, RLS/grants/locks/context cleanup and real Hibernate updates.
- Immediate membership key, deferred owner FK at commit, one user owning multiple organizations and transfer/removal/departure/rollback races.
- Actual HTTP sessions/CSRF/cookie rotation; principal binding, fresh A→B registry, registry failure, absolute/idle expiry, revocation and stale HTTP-session restoration.
- Both exact login/reset orders, delayed cookie response after reset and rollback, using real PostgreSQL/barriers/observable waits.
- Persisted HMAC limits, IP-first allocation, bounded expiry cleanup and closed-token rejection before expensive encoding.
- Encrypted atomic outbox, SMTP outside SQL, retries/expiry/erasure, lease recovery/fencing and duplicate-delivery limitation.
- Verified recipient-bound invitations, existing roles preserved, invalid tokens do not lock organizations, direct-role lookup exception and concurrent consume/revoke/resend.
- Real browser account→organization→invitation→reset flows, user/tenant-scoped query keys and no automatic mutation replay.

## Environment and limits

Java 21.0.13, Boot 4.1.2, PostgreSQL 18.6 (pinned image), Testcontainers 2.0.2; Node 24.22.1. Dedicated local Colima/Docker context: your-local-docker-context. Frontend and generator remain separate locked dependency graphs. Tests use disposable databases and local Mailpit; no real recipient or remote deployment.

No claim of production readiness, HTTPS delivery drill, restoration execution or M3 project/task isolation is made here. Those gates belong to their milestones. RLS trusts backend-established context; Java enforces RBAC. SMTP can duplicate and cannot recall a message in flight. A single active encryption key requires drain/cancel/reissue for rotation.

GitHub Free private-repository branch protection is unavailable. The disclosed user-authorized exception uses manual exact-head checks, independent review and a clean, task-owned diff. No bypass/admin merge or self-approval is permitted. This limitation remains until the account/repository capability changes.

## Secret-scan classification

Gitleaks flagged one historical synthetic invalid-password literal in the two-client proxy test. Redacted metadata and exact source span confirm it is sent only with newly randomized nonexistent example.test accounts. It is not a usable credential. `.gitleaksignore` contains only that commit/file/rule/line fingerprint; no rule/path/future finding is excluded. The fixture now uses a visibly invalid short value. The configured scan explicitly reads this single-finding classification and all other detections remain blocking.

## Final revision and merge

Source head: 4c14598dbcf877b462483517ef9a62079f782339. Independent complete-source review APPROVE at 8337930 and narrow final-delta approval at 4c14598. Reviewer independently executed 80 backend tests, 8 frontend tests, Spotless, frontend format/lint/types/build and generated-contract consistency; no failures/errors/skips. Parent reran final immutable-image Playwright (6 passed) and real proxy isolation; both runtime Trivy inventories had 0 HIGH/CRITICAL findings. Gitleaks full history passed with one explicitly classified historical synthetic-input fingerprint.

Exact-head CI: previous private verification — backend, frontend, compose-e2e and secrets SUCCESS. PR previous private verification merged at 2026-11-06T21:23:44Z as 7cf360fbba8d3bd9ef2120af48b4f7e5d887ac2d, after exact-head verification, clean tree and explicit conditional authorization. No admin bypass/self-approval/deployment. This documentary closure is recorded on the following authorized milestone branch, preserving the already-green reviewed merge revision.
