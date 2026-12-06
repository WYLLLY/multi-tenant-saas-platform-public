# M1 — TDD evidence

## Scope

M1 only. No identity, memberships, organization tables, project or task behavior.

## Minimal bootstrap

The Java entry point, Maven dependencies, datasource configuration, disposable PostgreSQL role initializer and test fixture enable execution. They are setup, not behavioral Red evidence. TenantTransactionExecutor initially throws UnsupportedOperationException as an unimplemented contract. Initial Spring defaults do not satisfy the acceptance tests.

## Matrix

| Guarantee | Evidence |
|---|---|
| Public liveness, readiness, closed API, safe errors, request ID | FoundationTest |
| Migrated schema and restricted runtime role | FoundationTest, PostgreSQL 18 |
| Same-connection tenant context, commit/rollback reset | FoundationTest, pool size one |
| RLS synthetic isolation and nested transaction rejection | Additional focused database tests |
| Readiness down with liveness up during DB outage | Separate outage test |
| Validation and sanitized unexpected errors | Focused advice tests |
| Module boundaries | ArchUnit |
| Real frontend/backend flow | Vitest and Playwright over Compose |

Commands and observed results will be recorded as they run. No checks are claimed complete yet.

## Backend Red — 2026-11-06

Command: `cd backend && mvn -B -ntp test` with Java 21.0.13, Docker context your-local-docker-context, real PostgreSQL 18.0 and pool size one.

Observed: 12 tests, 3 passed, 5 failures, 4 errors, 0 skipped. Startup and SQL connectivity succeeded. Exceptions below demonstrate missing behavior, not unavailable infrastructure.

- com.acme.saas.ArchitectureTest.webAndTenantInfrastructureDoNotDependOnEachOther: PASS 
- com.acme.saas.ArchitectureTest.modulesHaveNoCycles: PASS 
- com.acme.saas.ErrorContractTest.unexpectedErrorsDoNotExposeInternalDetails: ERROR Request processing failed: java.lang.IllegalStateException: private-database-detail
- com.acme.saas.ErrorContractTest.invalidFieldsHaveStableProblemContract: FAIL No value at JSON path "$.code"
- com.acme.saas.FoundationTest.runtimeCannotCreateDatabaseObjectsOrAlterMarker: FAIL [create table app.forbidden(id int)] 
- com.acme.saas.FoundationTest.readinessIncludesSchemaAndLeastPrivilegeChecks: ERROR StatementCallback; bad SQL grammar [select ready from app.infrastructure_status where id=1]
- com.acme.saas.FoundationTest.managementEndpointsStayPrivate: FAIL [/actuator/health] 
- com.acme.saas.FoundationTest.responsesCarryFreshRequestIdAndNoStore: ERROR No value present
- com.acme.saas.FoundationTest.livenessIsPublicAndContainsNoDetails: PASS 
- com.acme.saas.FoundationTest.unknownApiIsClosedWithProblemJson: FAIL 
- com.acme.saas.FoundationTest.tenantContextIsLocalToOneConnectionAndTransaction: ERROR Tenant transaction not implemented
- com.acme.saas.FoundationTest.rollbackAndNextTenantDoNotLeakContext: FAIL 

## Frontend Red — 2026-11-06

`cd frontend && npm test`: 2 tests failed, 0 passed, 0 skipped. React mounted the bootstrap component successfully but neither the real-readiness view nor the unavailable state existed. Dependency resolution errors were resolved first and are not counted as Red.

## Separate migration command Red

`mvn -f backend/pom.xml -B -ntp -Dtest=MigrationCommandTest test`: 1 test, 0 passed, 0 assertion failures, 1 error, 0 skipped. Disposable PostgreSQL initialized successfully; the unimplemented migration command raised UnsupportedOperationException.

## Initial Green

`cd backend && mvn -B -ntp test`: initial 12 tests passed, 0 failures/errors/skips, after implementing security/error contracts, Flyway V001, schema readiness and transaction-local context.

## Second Green and refactor

`cd backend && ./mvnw -B -ntp verify`: 17 passed, 0 failures, 0 errors, 0 skipped; includes the separate migration command, synthetic RLS/JPA/JDBC isolation, nesting rejection and actual DB runtime-role outage/recovery. Spotless formatting verification passed. Pure M1 module boundaries are checked with ArchUnit; domain/repository boundaries will expand when those modules exist.

`cd frontend && npm test`: 2 passed, 0 failures/skips. TypeScript, ESLint and production build passed. A heading whitespace accessibility mismatch was fixed in the component, not by weakening the test. Dependency setup/certification failures are not Red evidence.

Images are pinned by digest; PostgreSQL was subsequently updated within the approved major to 18.6. Final regression against that exact image remains required.

## GitHub merge limitation

The private GitHub repository exists. GitHub returned HTTP 403 for branch protection: upgrading the personal account or changing repository visibility is required. Neither purchase nor public visibility is authorized. Do not claim protection exists or silently merge contrary to the plan. Finish CI/review first; if the limitation remains, report it with the concrete PR for an explicit process decision.

## Local OpenAPI Red

`backend/mvnw -f backend/pom.xml -B -ntp -Dtest=LocalDocumentationTest test`: 1 assertion failure, 0 errors/skips. Local documentation returned 200 and a valid document, but only the default unnamed API metadata. The test preceded the application-specific OpenAPI configuration.

## Dependency audit

`npm audit --audit-level=moderate`: 0 vulnerabilities after compatible tool upgrades and a narrow minimatch override to the fixed 11.0.1 API. Full frontend lint/tests/build remain required after this change.

A test setup issue with Testcontainers image-name compatibility after digest pinning was corrected explicitly with asCompatibleSubstituteFor; it is not Red evidence.

## Final local code verification (before Compose/review)

- Backend: `cd backend && ./mvnw -B -ntp verify` with PostgreSQL 18.6 pinned digest: 18 passed, 0 failed, 0 errors, 0 skipped. Includes local OpenAPI and formatting.
- Frontend: `npm run format:check`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build`: PASS; 2 tests passed, 0 failures/skips.
- Frontend `npm audit --audit-level=moderate`: PASS, 0 known vulnerabilities.
- `actionlint .github/workflows/ci.yaml`, `shellcheck infra/postgres/01-roles.sh scripts/init-local-env.sh`, `git diff --check`: PASS.
- Compose build, real-browser E2E, runtime image/secret scans, GitHub CI and independent review are still pending at this checkpoint; this is not a final milestone PASS.

## Review correction Red — stale visual indicator

Before the correction, `cd frontend && npm test` ran 3 tests: 2 passed, 1 failed, 0 skipped. A successful readiness check followed by a rejected refetch changed the text but retained the green indicator through cached query data. The new regression observed that stale visual success. The implementation now requires a non-error query state before rendering the operational indicator.

## Runtime-image scan failure and correction

CI run 42161676377 passed backend, frontend and secrets, plus the real Compose/Playwright flow, then failed its image gate. Trivy reported CVE-2026-109518 HIGH in Ubuntu apt 2.4.14 and libapt-pkg6.0, fixed in 2.4.15ubuntu0.1. The Dockerfile now fetches signed Ubuntu security updates over HTTPS and upgrades those packages before dropping privileges. No vulnerability suppression or scanner threshold relaxation was added. A clean scan and complete regression are required before acceptance.

Local Compose cold start passed; initial Playwright run: 4 passed (desktop/mobile), 0 failed/skipped. Final rebuilt-image E2E remains required after the review fixes.

## Frontend runtime-image correction

After the Java runtime fix, CI run 42162564323 confirmed a clean backend image but caught 6 frontend Alpine package findings (5 HIGH, 1 CRITICAL): brotli-libs CVE-2026-111497, curl/libcurl CVE-2026-92392, and libexpat CVE-2026-113351/117610/118370. The runtime Dockerfile pins the published fixes (brotli-libs 1.2.1-r0, curl/libcurl 8.23.0-r0, libexpat 2.10.0-r0), then returns to USER 101. No exceptions or ignored findings were added.

The first local Trivy run exhausted its default timeout while downloading the Java index; this is tooling preparation, not a security PASS. With the cached index and a longer timeout, the final backend scan returned 0 HIGH/CRITICAL. The frontend findings above were independently reproduced locally before its image correction.

## Final acceptance checkpoint

Final local complete regression: backend 18/18, frontend 3/3, actual Compose Playwright 4/4; no failed, errored or skipped required tests. Formatting/lint/types/build passed. npm audit: 0. Final runtime scans: backend and frontend both 0 HIGH/CRITICAL. Independent implementation review: APPROVE (m1-review.md).

GitHub code-head CI run 42193051165 on 1b2ab48 passed all four jobs: backend, frontend, compose-e2e (including image scans), secrets. Documentation-only finalization is checked again before merge. See m1-verification.md for current scope and the disclosed private-repository branch-protection limitation/manual gate procedure authorized by the user's renewed merge instruction.
