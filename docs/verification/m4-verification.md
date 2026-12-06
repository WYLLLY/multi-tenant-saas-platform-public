# M4 delivery verification

Scope: M4 on feature/m4-production-readiness, based on merged M3 revision9e087cd. Runtime correction revision6ae202ba5c884747d9f9bda9a12438a206562e2d; subsequent changes are verification documentation and observable test-pool readiness synchronization only. PR4 (prior private verification) records the exact final head, successful/failed CI attempts, final review binding and conditional merge. This report is local pre-merge evidence; it does not claim a future merge, deployment or post-merge test result.

## Delivered behavior

- Real five-area UI with product entry, identity clearing, tenant cancellation, scoped editor state, directory/workspace pagination, keyboard/mobile and actual Java APIs.
- Same-origin HTTPS proxy, Host cookie/CSRF/origin/session rotation/logout, CSP/HSTS/framing/referrer/no-store, sanitized413 and HTTP/header/pool/statement/lock/socket bounds.
- Private management metrics and low-cardinality HTTP/conflict/outbox measurements, safe Java/proxy logs, static OpenAPI and checked generated TypeScript.
- Explicit offline backup/snapshot/quarantine/restore/reconcile/release tooling. Complete newer approved ACL/catalog evidence is mandatory; stale credentials/sessions/tokens/emails cannot restore access. Actual SMTP credential recovery and allowed/revoked tenant operations are tested after reopening.
- Dedicated migration startup; no M4 functional migration. Flyway V001–V008 unchanged. Architecture/RBAC/ERD/threat model, production/incident/release/rollback/recovery runbooks delivered.

## Executed validation

| Check | Result | Passed | Failed | Errors | Skipped |
|---|---|---:|---:|---:|---:|
| Complete Maven verify after final runtime correction |PASS|139|0|0|0|
| Focused filter + restored PostgreSQL regression |PASS|13|0|0|0|
| Frontend Vitest |PASS|20|0|0|0|
| Node operator boundary tests, root and frontend cwd |PASS|5 per run|0|0|0|
| Full real HTTPS browser suite, desktop/mobile |PASS|12|0|0|0|
| Real full-stack operator recovery drill in disposable CI |PASS|1|0|0|0|
| Independent runtime-base Maven regression |PASS|137|0|0|0|
| Independent frontend/operator regression |PASS|20 +5|0|0|0|

Maven includes unit/API/integration, direct app_web grant/RLS/lock matrices, exact login/reset races, ownership commit constraints, cross-tenant lists/aggregates, project/task and revocation concurrency, lease/SMTP recovery, real restoration and fresh/M1/M2/populated-M3 migration checks. Spotless/ArchUnit/package: PASS. Frontend formatting/lint/typecheck/build, generated contract, actionlint/ShellCheck/Node syntax/whitespace: PASS. Frontend and generator npm audits:0 vulnerabilities. Actual two-client proxy-budget/XFF checks: PASS.

Complete HTTPS and full-stack restore/proxy/image checks ran successfully in CI42364086636 on a94bc49; that run's backend correctly failed136pass/1fail on the later-corrected503 case. It is not an all-green run. Final exact-head CI reruns all four jobs after the correction and is a mandatory separate merge gate; inspect PR4 rather than attributing an earlier run to a later revision. Both images in the successful Compose job report0 HIGH/CRITICAL; secret-history scan reports no leaks. A local duplicate Trivy download hit network EOF; CI's successful fresh scan provides the required image evidence, not that failed local attempt.

TDD evidence and exact focused commands/outcomes: [m4-tdd.md](m4-tdd.md). Independent review, corrected findings and independently executed scope: [m4-review.md](m4-review.md). Missing standalone origin-guard Red is explicitly recorded; its containing increment has valid behavioral Red. No retrospective Red, skipped test or weakened assertion is presented as PASS.

## Measured scope and limits

The bounded local workload uses10 organizations/100 projects/10000 tasks, one connection,50 sequential dashboard/page samples and10 Argon2 encode+verify samples. The recorded run is in m4-tdd.md; CI uploads performance.json for its own environment. No production throughput, concurrent capacity or SLA is inferred.

Recovery uses trusted newer independently reviewed evidence, not restored authorization. Missing or conflicting identity/project/catalog evidence stays quarantined. Business-data RPO remains the backup; lost history cannot be recreated. SMTP acceptance may duplicate delivery. RLS trusts the backend context and does not defend root/backend compromise. Audit is not DBA-proof. Off-host encrypted backup storage, real external SMTP and public certificates remain operator responsibilities; they are not fabricated deployments.

Private GitHub Free does not enforce branch protection here. The previously authorized exception uses manual exact-head four-job verification, independent review and conditional merge; no self-approval/admin bypass. Registry publishing/remote hosting are not performed. Ruff/Redis/Kafka/ledger checks are not applicable to this stack.

After the authorized merge, repeat the complete configured regression and obtain a fresh independent whole-project review. Record the merged SHA, actual results and any corrections in PR4's final handoff and a local audit artifact; never infer them from these pre-merge results.
