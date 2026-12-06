# Whole-project audit and readiness correction

Scope: all implemented M1–M4 functionality after PR4 merged at644742d426d99b0ac53a487c45c0883d8cbe5cbb. This is a corrective follow-up within M4, not another milestone or product feature. The French plan, modular architecture, permissions, ownership/concurrency protocols and migrations V001–V008 remain unchanged.

## Fresh independent review

A new read-only reviewer, `/root/global_postmerge_review`, audited the entire merged repository independently of the M4 reviewer: login/reset and registry binding, CSRF/cookies, organization ownership and direct-role RLS/grants/locks, project/task RBAC/versioning/revocation, transactional email/lease fencing, recovery, frontend identity/tenant transitions, delivery/CI and documentation.

Independent execution on644742d:62 PostgreSQL/security tests passed,0 failed,0 errors,0 skipped (SessionSecurity17, OrganizationSql9, Concurrency7, TaskConcurrency6, MembershipRevocation7, Outbox5, RecoveryRestore11). Operator tests5 passed/0 failed/0 errors/0 skipped. Parent post-merge full regression:139 backend,20 frontend,5 operator and12 HTTPS E2E passed without failures/errors/skips; actual two-client proxy test passed. All four CI jobs on merged644742d passed in run42365522503. These successes did not hide the source finding below.

Original independent verdict: REQUEST_CHANGES for one Medium operational correctness finding; no other confirmed auth/isolation/ownership/RBAC/email/recovery finding.

## Confirmed finding and reproduction

Location: SchemaHealthIndicator, original lines25–35. Readiness checked only the V001 history marker, infrastructure_status and negative DDL privileges. On a new disposable PostgreSQL18 database with all migrations applied, the reviewer independently revoked SELECT on identity.users from app_web. A direct app_web login snapshot query then failed SQLSTATE42501 while readiness still returned UP. A load balancer could keep routing users to an application unable to authenticate. This was availability/contract correctness, not authorization bypass. Plan M1 requires readiness to verify indispensable privileges; the check had not evolved with later milestones.

## Test-first correction

Before application changes:

```sh
backend/mvnw -f backend/pom.xml -B -ntp -Dtest=ReadinessPrerequisitesTest test
```

Behavioral Red:13 failed,0 passed,0 errors,0 skipped. Eleven real grant revocations cover schema/table/column/function prerequisites across identity, sessions, organizations, projects/tasks and email outbox. A separate direct connection verifies session_user=current_user=app_web and the actual login query's42501; another test marks V008 unsuccessful. The unchanged liveness must remain200; each administrative fixture restores the exact removed privilege in finally and successful restoration recovers readiness200.

Minimal Green: the concrete indicator requires all eight successful current migrations and the web schema/table/column/function grants defined by V001–V008. It checks each required privilege individually; PostgreSQL's comma-list ANY semantics cannot mask a missing SELECT behind another granted permission. Missing objects or lookup errors fail closed. No tenant/business rows are read, no writes or permission repair occur, and no new interfaces/frameworks/migrations are introduced.

Focused Green:

```sh
backend/mvnw -f backend/pom.xml -B -ntp -Dtest=ReadinessPrerequisitesTest,AvailabilityTest test
```

16 passed,0 failed,0 errors,0 skipped. Refactor: remove redundant parameter pairs in the fixture and apply Spotless, retaining the exact HTTP/SQL/security assertions. Complete Maven verification and all configured CI checks are required on the final corrective revision; their exact SHA and independent follow-up verdict are recorded in the corrective PR and final handoff.

## Scope of the readiness guarantee

Readiness now verifies the current web runtime's positive prerequisites as well as existing negative DDL checks, connectivity and the infrastructure marker. It does not replace the complete RLS/grant/constraint security tests, release checks or recovery's catalog-integrity reconciliation; it is not an arbitrary catalog-drift monitor. It does not prove external SMTP delivery or off-host backup availability. Liveness is independent. Failures remain sanitized; no credentials, tokens or catalog details are exposed publicly.

The initial M4 report's standalone HTTPS-origin Red limitation remains disclosed; this corrective increment has its own valid13-case behavioral Red. Local duplicate image scans encountered download transport failures; successful exact-head CI image/history/dependency gates provide the required scan evidence. No production deployment, registry publication, capacity SLA or complete-server-compromise guarantee is claimed.

## Complete corrective regression

Parent execution after refactor: `backend/mvnw -f backend/pom.xml -B -ntp verify` PASS152 passed/0 failed/0 errors/0 skipped, including Spotless/package, direct app_web security/concurrency and real restoration/migration tests. Frontend formatting/lint/typecheck/build/contract PASS; Vitest20 passed/0 failed/0 errors/0 skipped; operator5 passed/0 failed/0 errors/0 skipped. Actionlint/ShellCheck/Node configuration/whitespace checks PASS. The corrected local HTTPS Compose stack builds and reaches healthy readiness. Final CI re-executes all browser/restore/proxy/dependency/image/history gates; no pending job is reported as PASS here.
