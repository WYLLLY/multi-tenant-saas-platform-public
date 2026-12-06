# M3 — test matrix and Red/Green evidence

Authorization: the user requested M3 after a fully green M2 merge, with the same TDD, independent review, full regression and conditional merge. Base: M2 merge 7cf360f; branch feature/m3-projects-tasks. No M4 implementation or deployment.

## Acceptance matrix

| Slice | Required behavioral evidence |
|---|---|
| V007 projects/collaborators | Real app_web, forced tenant RLS, immediate tenant-composite FK targets, immutable IDs, restricted writes |
| Projects/API | Owner/Admin manage; Member sees only collaborator projects; foreign IDs, lists/search/pagination and genuine JPA versioned updates |
| V008 tasks/assignment | Correct organization/project references, nullable assignee bound to a collaborator, no runtime delete, immutable scope columns |
| Tasks/API | Visible-parent checks, create/partial edit, status/priority/due date, expectedVersion, archive/restore and invalid assignment rejection |
| Revocation | Organization SHARE work vs UPDATE membership/collaborator/lifecycle changes, observed waits, rights reread, atomic unassignment and version increments including archives |
| Optimistic edits | Two edits of the same version: one success and one409; no silent overwrite |
| Dashboard | Only accessible active projects/tasks, own assignments and unfinished overdue tasks before UTC today |
| Frontend | Real project list/workspace/task editor, scope-keyed caches, errors/conflicts, no mocked acceptance API |
| Delivery | Fresh/M2 upgrade, complete baseline regression, contract/type sync, scans, exact-head CI and independent review before merge |

## Bounded implementation choices

- Existing concrete OrganizationService read/write scopes remain authoritative; no new service interfaces or buses. Project/task persistence stays internal.
- Project creators become collaborators; other Owner/Admin users must also be collaborators to receive an assignment.
- Security removal clears assignments and increments affected task versions before deleting access, including archived resources. It never restores other archives.
- Project/task mutations require expectedVersion; partial task updates distinguish omitted nullable fields from explicit null.
- Lists use bounded offset pagination with allowlisted sorting and UUID tie-breaks. Search is parameterized with literal wildcard escaping.

Recorded Red/Green outcomes follow as executed. Infrastructure/compiler failures do not count as behavioral Red.

## P1 — project persistence Red

`-Dtest=ProjectSchemaTest test`: 1 behavioral assertion failure, 0 errors/skips; the real M2 context/DB starts and to_regclass confirms app.projects is absent. A fixture package-shadowing compilation error was corrected beforehand and is not Red evidence. V007 follows the recorded behavioral Red.

## P1 Green / P2 API Red

ProjectSchemaTest: 1 passed, 0 failures/errors/skips after V007, covering actual app_web RLS, composite FK failures, immutable fields and forbidden link-table locks.
ProjectApiTest before application code: 6 assertion failures, 0 errors/skips; authenticated M2 fixtures work, project creation returns404 instead of201. Concrete project/controller/persistence services follow this Red.

## P2 Green / T1 schema Red

ProjectApiTest: 6 passed, 0 failures/errors/skips after concrete project services. Query literal escaping was corrected during implementation compilation, not presented as Red. Owner/Admin management, Member visibility, safe collaborator lists, genuine Hibernate version updates, archive/restore, escaped search and pagination pass.

TaskSchemaTest before V008: 1 behavioral assertion failure, 0 errors/skips; project persistence works and app.tasks is absent. Composite assignment/FK/grant cases are prepared before task schema creation.

## T1 Green / T2 and concurrency Red

TaskSchemaTest: 1 passed after V008, 0 failures/errors/skips. Real app_web cannot assign outside the project's collaborators or change/delete task scope; database FKs prevent deleting an assigned collaborator.
TaskApiTest: 8 behavioral assertion failures before task application code, 0 errors/skips (creation404 instead of201). TaskConcurrencyTest was also written before application code; its initial Red stops at missing task creation, not at an observed lock race. Final passing runs must demonstrate its actual barriers/waits; the initial failure is not claimed as a lost-update reproduction.

## Task API and access-revocation corrections — Red

First TaskApiTest implementation run: 8 tests, 6 passed, 2 assertion failures (unknown scope property accepted200; fractional expectedVersion coerced and returned409 instead of400), no errors/skips. Additional numeric-enum test reproduced ordinal acceptance200 instead of400. JSON contract is made strict rather than coercing these inputs.

`-Dtest=TaskApiTest#numericEnumValuesAreNotAcceptedAsOrdinals,MembershipRevocationTest test`: 6 assertion failures, 0 errors/skips. Assigned collaborator/member deletion failed409 because dependent assignments were not cleaned; audit rollback probe proved its failure point was never reached. A pending invitation actually recreated removed membership (200 instead of400). This confirmed stale-grant gap is fixed within M3's access-revocation boundary: removal/leave also revokes matching pending invitations and cancels their encrypted jobs under the same organization lock. This is a security-consistency clarification, not new product scope.

Cleanup includes archived resources, increments affected task versions, locks affected projects in UUID order and preserves the same user's other-tenant access. No organization→security-user lock inversion: recipient email is immutable and read without acquiring a user security lock.

Jackson3 moved numeric-enum handling to datatype.enum features. The first corrective run failed application property binding (20 context errors); this is a configuration error, not additional behavioral Red. The supported setting was verified from the actual BOM-managed Jackson/Boot classes before rerunning the unchanged tests.

## Task/access Green / dashboard Red

TaskApiTest (9), MembershipRevocationTest (5), TaskConcurrencyTest (6): 20 passed, 0 failures/errors/skips after strict JSON and atomic revocation corrections. The six concurrency scenarios actually observe advisory/row/organization lock waits, demonstrate one JPA winner, both archive/edit orders and revocation boundaries.

DashboardTest before dashboard code: 2 assertion failures, 0 errors/skips; task/project fixtures succeed, aggregate endpoint404 instead of200. A fixed future Clock with a non-UTC zone distinguishes UTC business date from system/clock-zone date. A single aggregate SQL statement will provide one statement snapshot for all counters.

## Dashboard/access Green and API-contract Red

DashboardTest (2) and expanded MembershipRevocationTest (7): 9 passed, 0 failures/errors/skips. Both invitation-acceptance/removal orders are exercised with observable waits; the old grant cannot revive membership. UTC aggregate tests exclude private projects, both archive levels and foreign tenants.

LocalDocumentationTest: 1 behavioral failure before nullable TaskView schema correction; hidden PATCH-tracking-field submission test already passes under strict parsing and needs no extra runtime change. Export mode is only for intentionally updating the contract; full CI verification never uses it.

## Contract Green / frontend Red

LocalDocumentationTest exports the complete M3 contract successfully after nullable task-field correction. Current schema includes projects/tasks/dashboard and omits private PATCH presence flags. Hidden-flag submission already returned400 under strict parsing.
Frontend before M3 components: 8 existing tests pass and 3 new route/control assertions fail (11 total, no errors/skips). Project/dashboard routes still return the fallback page. New screens follow this behavioral Red.

## Complete backend regression before frontend implementation

`backend/mvnw -f backend/pom.xml -B -ntp verify`: **115 passed, 0 failures, 0 errors, 0 skipped**, including Spotless, all M1/M2 behavior, fresh/M1/M2 migration checks, module boundaries and M3 SQL/API/concurrency/UTC aggregation. No export flag is used.

Initial TaskConcurrencyTest Red: 6 assertion failures, no errors/skips, at missing task creation as described above. Frontend expansion Red: 14 tests, 8 passed and 6 assertion failures (three missing routes, two error messages, stale CSRF after401). Existing controls remain intact.


## Frontend Green and acceptance setup

`npm test`: 14 passed, 0 failed/errors/skipped after implementing real project/dashboard routes, collaborator-assignment and invalid-login messages, and clearing the cached CSRF token on401. `npm run lint`, `typecheck`, and `build` pass. Components use generated Java response types, user/tenant query keys and explicit versioned saves. The native task dialog keeps a local snapshot on409 and asks before reloading/discarding it.

Test scaffolding refactors the existing real account/email helper for reuse; no API mock is used in Playwright. The M3 acceptance scenario covers private-project denial, collaboration, task assignment, aggregate counts, two real editors conflicting, both archive levels, cleanup/revocation and tenant switching on desktop/mobile. These are acceptance tests extending the earlier route/control behavioral Red; no retrospective Red claim is made for adding an acceptance scenario after implementation. An accidental formatter invocation from the root found no src/e2e files; rerunning from frontend succeeded and this tooling error is not behavioral Red.


## Final CI image-security Red

Run42306318550 atd0a3b89: backend/frontend/secrets jobs pass and all8 Playwright tests plus proxy checks pass. Runtime scan exits1: frontend musl-utils1.2.6-r2 has one HIGH finding CVE-2026-107891, fixed in1.2.6-r3. This is a genuine security-gate Red before changing the Dockerfile, not a test harness or dependency-installation failure. Official Alpine v3.24 secdb confirms musl1.2.6-r3 fixes that CVE: https://secdb.alpinelinux.org/v3.24/main.json (retrieved via curl after the web tool could not open it).

Inventory shows local arm64 also retained musl-utils r2 while musl itself was r3. Earlier cached local scans returned zero; they do not override the fresh CI finding. Pin both musl and musl-utils to1.2.6-r3, retaining all existing package fixes and non-root UID101. No CVE exception, severity filter, assertion or scanning gate is weakened. A fresh scanner-cache rerun and rebuilt-image regression follow.


## Runtime security Green and regression

Fresh-cache scan of the original immutable image also exits1 with the same single HIGH/r2 finding. After the targeted patch, the same fresh database/scanner scans rebuilt frontend image sha256:8d196cd91c3e120d23c89b85f41f55a1cddc3941328cf14a32fba042292f9b83: exit0, zero HIGH/CRITICAL, both musl packages1.2.6-r3. Actual runtime UID/GID remains101; `nginx -t` passes on the Compose network. A first configuration probe outside that network could not resolve backend; it was an environment probe error, not feature/security Red.

Rebuilt-image full Playwright:8 passed,0 failures/errors/skips. Frontend unit14/0/0/0, format/lint/types/build and real proxy isolation pass again. Local fixture administration reset only REGISTER_IP and CONSUME_VERIFICATION_IP technical counters after checking that all local DB users are example.test fixtures; business data, per-account counters and production limits were unchanged. CI starts from a disposable empty DB and uses no such reset. Backend application/contract sources remain unchanged; final CI reruns its full115-test regression.
