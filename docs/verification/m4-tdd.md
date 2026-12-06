# M4 — acceptance matrix and TDD evidence

Authorization: implement M4, independently review, merge only when green, then independently review and regress the whole merged project. Base9e087cd; branch feature/m4-production-readiness. Production readiness is a local verified delivery artifact, not an external deployment.

| Internal slice | Test-first acceptance / real evidence |
|---|---|
| Delivery hardening | Security headers, JSON and form/body bounds, timeouts, secure production origin/cookie, private management metrics, fixed low-cardinality labels |
| Browser scope and UX | Five real API screens, cancellation and rejection of delayed tenant responses, identity clearing, pagination, keyboard/mobile, conflict/expiry/revocation and hostile text |
| HTTPS Compose | Dedicated TLS proxy configuration, real Secure/HttpOnly/Host cookie, CSRF/origin/session rotation/logout, HSTS/CSP, protected internal endpoints, non-root/read-only images |
| Closed restore | Real backup then password/revocation/owner changes; quarantined restore invalidates all restored grants/tokens/emails, forces reset, reconciles explicit external ACL evidence, refuses incomplete proof, reopens only after checks |
| Operations and scale | M3→M4 migration validation (no functional migration by default), SMTP recovery, bounded10-org/100-project/10000-task measurements, Argon2 timing, operator/release/rollback/backup runbooks, threat model/RBAC/ERD |
| Exit | Complete configured regression, dependency/image/history scans, final independent source review, exact-head CI, conditional merge; whole-project independent review and regression after merge |

For each slice record the actual behavioral Red before application changes, minimal Green and refactor. Infrastructure/compiler failures are distinct. PostgreSQL constraints, locks and restored data use disposable real databases, separate fixture administration and direct app_web assertions. No API mocks in acceptance E2E; browser network interception may delay an actual response but never replaces it.

No new product scope, speculative Java interfaces, message broker or functional migration is planned. Restoration runs as an explicit offline operator process; no recovery credentials or privilege is available to the web application.


## HTTP and observability slice

ProductionHardeningTest before code:3 behavioral failures,0 errors/skips (missing CSP/referrer policy; known-length and chunked oversized JSON403 instead of413). Same3 tests pass after the bounded JSON filter and headers. No fabricated request/bootstrap failure is counted.

ObservabilityTest before code:3 behavioral failures,0 errors/skips (internal metrics401, missing outcome counter and outbox gauges). ProductionConfigurationTest's initial failure was an invalid fixture missing an email key, not a valid HTTPS-origin Red; it is excluded from behavioral Red evidence. That test fixture is corrected to test the real production guard. No retrospective origin Red is claimed. Metric assertion waits for the filter's completion event because a client may observe flushed headers before the finally block increments the counter; this is not a scheduling sleep.

Frontend slice before code:14 existing tests pass,4 behavioral failures (old actor cache retained on switch/expiry, missing member pagination, organization tab state retained across direct tenant transition). After scoped cancellation/purge, keyed organization state and pagination:18 pass,0 failures/errors/skips; typecheck passes.

## Delivery and browser follow-up evidence

Commands below use repository configuration: `backend/mvnw -f backend/pom.xml -B -ntp -Dtest=CLASS test`, `npm --prefix frontend test -- --run FILE`, and `E2E_HTTPS=1 E2E_BASE_URL=https://127.0.0.1:8443 npm --prefix frontend run test:e2e -- FILE`. All PostgreSQL feature tests use disposable PostgreSQL18.6, never this checkout's persistent Compose volume.

| Test-first command selector | Behavioral Red | Green / refactor |
|---|---|---|
| ProductionHardeningTest |3 failed,0 passed/errors/skipped: absent headers, oversized known/chunked JSON rejected403 instead of413 |3 passed: bounded replaying filter; headers also precede early errors |
| ObservabilityTest |3 failed,0 passed/errors/skipped: management access, missing outcome/outbox metrics |3 passed: separate management port and bounded metric values |
| WorkspaceIsolation.test.tsx (first slice) |4 failed,14 passed,0 errors/skipped: stale actor cache, expiry, directory pagination, tenant tab state |18 passed after cancellation/purge and keyed local state |
| WorkspaceIsolation.test.tsx (entry/pagination increment) |2 failed,18 passed,0 errors/skipped: root diagnostic instead of product; inaccessible workspace page2 |20 passed: product entry and reusable page controls |
| https.spec.ts (initial) |1 failed,1 passed,0 errors/skipped: no HSTS |2 passed, later both desktop/mobile in complete suite |
| ProductionHardeningTest,LocalDocumentationTest |2 failed,2 passed,0 errors/skipped: early errors lacked CSP; missing static413 contract |4 passed; generated TypeScript checked against exported canonical contract |
| https.spec.ts (proxy413) |1 failed,1 passed,0 errors/skipped: HTML proxy413 instead of sanitized problem JSON |Custom bounded JSON413; complete HTTPS suite12 passed |

Certificate generation, test certificate serial paths and internal-management health wiring were infrastructure corrections, not behavioral Red. All existing readiness assertions remain; their diagnostic page moved from `/` to `/status`. API response delaying in Playwright fetches the real Java result and only controls its arrival; it does not manufacture data. Login/logout cookie assertions compare boolean predicates to avoid disclosing secrets in failure output.

## Closed recovery and review-driven TDD

| Focused command selector | Behavioral Red | Minimal Green / refactor |
|---|---|---|
| RecoveryRestoreTest (initial4) |4 failed,0 passed/errors/skipped; offline recovery bootstrap had not sanitized state |Implemented concrete offline administrator CLI; dedicated pg_dump/pg_restore drill |
| RecoveryRestoreTest restored registry checkpoint |1 failed,0 passed/errors/skipped:1 restored auth grant instead of0 |Atomic credential/session/token/email invalidation and current ACL reconciliation |
| RecoveryRestoreTest,RuntimeTimeoutTest review regressions |3 failed,4 passed,0 errors/skipped after fixture corrections: changed catalog accepted, SQL timeout0, lock waiter exceeded bound |Runtime pool init SQL and exact logical catalog comparison;8 focused tests passed including measured workload |
| RecoveryRestoreTest incoming membership |1 failed,0 passed/errors/skipped: another LOGIN role could SET ROLE app_web despite NOLOGIN |Reject runtime memberships in both directions; operator preflight before pg_restore |
| RecoveryRestoreTest function literal comparison |1 failed,0 errors/skipped: overbroad CHECK-cast normalization collapsed distinct function SQL |Canonicalize only the specific equivalent CHECK text-array representation |
| RecoveryRestoreTest catalog/verification additions |3 failed,0 passed/errors/skipped: missing unique-index/trigger checks and stricter current verification state |Compare indexes/triggers; restored AND current verification; final recovery11 passed |
| `node --test scripts/operations.test.mjs` preflight regression |1 failed,4 passed,0 errors/skipped: absent pre-restore quarantine validation |5 passed: stop/quarantine/check/restore/reconcile order; no automatic reopen |

An earlier review-test run had3 setup errors (administrative fixture/drained pool) and1 behavioral failure. It is not substituted for the subsequent valid3-failure/0-error Red. Missing invitation updated_at, unqualified deferred constraint and fixture connection eviction were setup/implementation errors corrected before Green; none count as new behavioral evidence. The production-origin fixture's missing-key error remains excluded, as stated above.

Recovery is tested through actual restored PostgreSQL, real HTTP login/reset and a separate CLI JVM. Tests assert failed proof/catalog/release stays closed; late invalid owner reconciliation rolls back the entire sanitization; incoming role escalation is reproducible before rejection; post-restore verification never becomes less strict. Password/epoch/token/email state is never taken from the backup as current authorization evidence. Node boundary tests do not replace these SQL/HTTP tests.

## Regression evidence before immutable review

Environment: macOS host; Java21.0.13; Spring Boot4.1.2; PostgreSQL18.6; Maven3.9.11; Node24.22.1. Docker uses the dedicated your-local-docker-context context. Testcontainer fixture credentials are disposable, separate from the direct app_web assertions. No production data or remote service is used.

- PASS: `backend/mvnw -f backend/pom.xml -B -ntp verify`:137 passed,0 failed,0 errored,0 skipped; includes ArchUnit, grants/RLS/locks, deterministic login/reset and revocation races, owner commit constraints, SMTP/outbox recovery, fresh/M1/M2/populated-M3 migration checks and11 restore tests. Spotless and packaging pass.
- PASS: frontend format/lint/typecheck/test/build:20 passed,0 failed,0 errored,0 skipped. OpenAPI export comparison and generated TypeScript check pass. Frontend/generator npm audits:0 vulnerabilities.
- PASS: real HTTPS Playwright desktop/mobile:12 passed,0 failed,0 errored,0 skipped. This includes accounts, organizations, projects/tasks, conflict/archive/revocation, hostile text, keyboard, same-browser identity transition, delayed tenant response cancellation and secure-cookie/CSRF/origin/logout/headers/body bounds.
- PASS: two real proxy clients retain separate IP budgets; forged XFF cannot change them. Curl validates the disposable CA/hostname separately from the explicitly scoped browser-certificate exception.
- PASS: operator boundary5 tests; actual non-destructive Compose backup/snapshot smoke produces a private archive/digest/completion receipt and newer snapshot. Local persistent-volume restore is intentionally not run; real restore is isolated in Testcontainers and additionally configured for the fresh CI Compose stack.
- PASS: actionlint, shellcheck, Node syntax, git diff whitespace. Ruff/Redis/financial ledger checks are not applicable to this Java SaaS.

The first full backend regression found a real management-port matcher bug: FoundationTest expected401 but got404 because Boot's same-port management property matched the public port. The matcher now requires distinct ports; the unchanged assertion and full137-test regression pass. Root-invoked Prettier briefly reformatted the excluded generated TypeScript; the generator restored canonical output and both independent contract/format checks pass. No assertions were removed to obtain Green.

Measured local fixture:10 organizations,100 projects,10000 tasks; one web connection;50 sequential HTTP samples each. Dashboard p50=10.468ms/p95=13.620ms; task page p50=12.361ms/p95=16.356ms. Argon2 encode+verify10 samples p50=52.786ms/p95=60.286ms. These are local measurements, not production capacity, a load test or an SLA. CI uploads its own performance.json.

Final source review, exact-head GitHub checks, runtime image/history scans, conditional merge and the subsequent merged-project audit are recorded separately when completed. They are required exit gates, not inferred from this pre-review run.

## First GitHub run and runner corrections

Run42348445342 on d3f2480: backend and history-secrets PASS; all12 HTTPS browser tests PASS. Frontend failed5 operator fixture setup tests because the test resolved its script from the caller's working directory (CI runs from frontend). Reproduced locally with `cd frontend; node --test ../scripts/operations.test.mjs`:0 passed/5 failed/0 skipped. Fixed the fixture path relative to import.meta.url; application behavior/assertions are unchanged. Both caller directories now execute the same5 checks.

The CI-only full-stack drill encountered a closed pooled HTTPS socket after a synchronous backup subprocess blocked Node's event loop. Each drill HTTP call now uses Connection:close so CLI subprocess duration cannot race its pooled socket. Sanitized phase markers identify subsequent failures; business/security assertions and strict CA verification remain. This is test-transport setup, not a new application-behavior Red. A local Trivy DB download failed with unexpected EOF; it is infrastructure failure, never a clean image-scan result; retry uses the official alternate OCI database mirror.

The independent reviewer reran Maven with the verified Colima socket after2 infrastructure-only attempts:137 passed/0 failed/0 errors/0 skipped. Frontend20 and operator5 plus contract check independently PASS. The review found and corrected a stale M1–M3 security-model sentence; no confirmed runtime/security finding remained on d3f2480. Final revision follow-up and CI remain required.

## Quarantine failure classification correction

Run42364086636 on a94bc49: frontend, secrets and Compose E2E PASS, including12 browser tests, the real Node operator backup→post-backup transfer/departure/logout-all→quarantine/restore→sanitization→verified release→old-password/cookie denial→fresh SMTP reset→allowed/revoked tenant checks. Both runtime-image scans report0 HIGH/CRITICAL. Backend failed136 passed/1 failed/0 errors/0 skipped: RecoveryRestoreTest's existing503 assertion received500 when session transaction startup raised CannotCreateTransactionException rather than DataAccessException.

Before runtime correction, `backend/mvnw -f backend/pom.xml -B -ntp -Dtest=DatabaseFailureFilterTest test` reproduces1 behavioral failure/1 passed/0 errors/0 skipped: wrapped transaction acquisition escapes the outer failure boundary instead of sanitized503. A prior constructor-signature compile error is setup only and not this Red. The unchanged real restoration assertion also supplies CI behavioral Red.

Minimal correction recognizes the specific CannotCreateTransactionException alongside DataAccessException in the existing cause-chain traversal. Unrelated failures still propagate; committed responses are not rewritten. No broad catch-all503 or assertion relaxation. Focused `-Dtest=DatabaseFailureFilterTest,RecoveryRestoreTest test`:13 passed/0 failed/0 errors/0 skipped. Spotless refactor applied; full139-test regression and final follow-up review are required before merge.

## Post-release fixture readiness

Final-head run42364698063 on3542e8b correctly returns503 during quarantine. It then catches a distinct fixture readiness race:138 backend tests pass/1 fails/0 errors/0 skips because the retained one-connection Hikari pool has not reconnected after NOLOGIN is removed; the first post-release401 assertion instead sees503. The actual full-stack operator drill restarts services and passes, including old-credential denial.

Correction is confined to test synchronization: after release/soft eviction, Awaitility observes SELECT1 through the real app_web runtime pool (15s bound), then executes the unchanged one-shot401 assertion. It does not poll authorization, accept503, sleep for scheduling, weaken assertions or change runtime behavior. BeforeEach already uses the same observable pool recovery. Complete regression and CI are rerun; no previous source-only approval substitutes for this follow-up.
