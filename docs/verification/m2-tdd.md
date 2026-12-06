# M2 — test-first evidence and matrix

Authorization: on 2026-11-06 the user authorized M2 through M2.F after the green M1 merge, then M3, with conditional merges, independent review and full tests. M1 merged as d7fd316; M2 starts on feature/m2-identity-organizations. No M4 scope.

## Ordered increments

- A: identity/session schema, cookies/CSRF, login/logout, persistent limiting and locked credential/session decisions.
- B: encrypted durable email, registration/verification/recovery and exact login/reset race.
- C: organizations/owner/memberships/RLS/discovery/audit.
- D: RBAC, membership changes, departure and transfers.
- E: invitations with consumption/rotation/recovery.
- F: integrated real frontend and complete regression.

## Required matrix

| Area | Required evidence |
|---|---|
| Schema/grants | Fresh/upgrade Flyway, direct app_web allowed/forbidden SQL, token/session invariants |
| Sessions/CSRF | Actual cookies, fixation, new registry binding, invalid/expired session, logout/all, refreshed CSRF, no default accounts |
| Login/reset | Real PostgreSQL interleavings in both orders, delayed HTTP success, reset rollback |
| Identity tokens | Expiry, one-time use, resend/resend and consume races, no credential replacement on re-registration |
| Rate limits | Persistent atomic account/IP counters, generic replies and no raw email keys |
| Mail | Atomic enqueue, encryption/erasure, retry/permanent error/lease recovery/fencing, real Mailpit E2E |
| Tenant | RLS/grants/locks under app_web, discovery exception, correct-parent references and no context leak |
| Owner/RBAC | Deferred FK at commit, roles, last-owner preservation and concurrent transfer/removal |
| Invitations | Recipient verification, precheck before lock, acceptance/revocation/resend race, existing membership unchanged |
| Frontend | Actual Java flows, correct CSRF lifecycle, session/tenant cache reset, no mocked acceptance APIs |
| Delivery | Complete backend/frontend/E2E regression, scans, CI, independent review and exact-head merge checks |

Recorded outcomes follow as each Red and Green is executed. No unexecuted gate is claimed passed.

## A1 — identity/session schema Red

`backend/mvnw -f backend/pom.xml -B -ntp -Dtest=IdentitySchemaTest test`: 1 test, 1 assertion failure, 0 errors/skips. M1 context and DB connection succeeded; to_regclass confirmed identity.users did not exist. Test written before V002/V003.

## A1 Green

`-Dtest=IdentitySchemaTest test`: 1 passed, 0 failures/errors/skips after V002/V003. Validated one current token and immutable session-binding grants as direct app_web.

## A2 HTTP/session Red

`-Dtest=SessionSecurityTest test`: 7 tests, 7 assertion failures, 0 errors/skips. Real DB schema/fixtures and Argon2 setup succeeded; GET /auth/csrf returned 401 rather than the required 200, so the new authentication flow was not exposed. Dependencies were prepared before this run and are not Red evidence.

## A2 Green and correction

`-Dtest=SessionSecurityTest test`: 7 passed, 0 failures/errors/skips. First implementation had 6 passes and 1 behavioral failure: rejected credentials traversed the same provider twice through the implicit parent AuthenticationManager, doubling persisted counters. A single explicit ProviderManager without a parent corrected the cause. Argon2 verification, exact snapshot revalidation under user FOR UPDATE and registry insertion commit together. Security configuration moved into identity to retain acyclic modules.

## B1 HTTP/account Red

`-Dtest=AccountFlowTest test`: 4 tests, 4 assertion failures, 0 errors/skips; CSRF and DB work, public account routes return 404 instead of 202. Test cases were written before V004 and account/email application code. Registration will accept email/display name; credentials are chosen only after proof of email control, avoiding pre-account takeover.

## B1 Green / B2 worker Red

`-Dtest=AccountFlowTest test`: 4 passed, 0 failures/errors/skips. Standard Clock wiring was corrected during setup; it is not feature Red.

`-Dtest=OutboxWorkerTest test`: 5 tests, 1 passed, 4 behavioral failures, 0 errors/skips against the deliberately inactive worker signature. Real encrypted jobs were enqueued before assertions. This runner/API bootstrap is separate from the behavioral failures (no send, no expiry processing or lease recovery).

## B2 Green and exact reset concurrency

`-Dtest=OutboxWorkerTest test`: 5 passed, 0 failures/errors/skips. The SMTP implementation is an explicit BOM-managed compile dependency for 5xx classification; a compile-scope correction is not behavioral Red. Worker claims/finalizes under app_mailer, sends outside SQL, fences attempt UUIDs and erases terminal payloads.

Expanded `SessionSecurityTest`: 12 tests, 11 passed, 1 behavioral failure (foreign Origin with otherwise valid CSRF returned 200 instead of 403). Added an Origin check before CSRF. The eleven passing scenarios include real reset between successful Argon2 match and login revalidation; inverse order observed via pg_blocking_pids and an advisory-lock fixture trigger; delayed HTTP login response after committed reset; reset rollback; and A-to-B registry replacement. Test-only barriers and trigger are not runtime hooks.

## B regression and C1 schema Red

Identity/mail/session focused regression: 21 passed, 0 failures/errors/skips.

`-Dtest=OrganizationSqlTest#schemaExistsAndRlsIsForcedForEveryTenantTable test`: 1 assertion failure, 0 errors/skips; identity schema and app_web connection succeeded, app.organizations did not exist. V005 follows this Red. The remaining direct-role assertions are prepared before migration.

## C1 Green / C2 API Red

Direct app_web SQL matrix: 7 passed, 0 failures/errors/skips.
`-Dtest=OrganizationApiTest#creationAndDiscoveryAreAtomicAndTenantScoped+realHibernateUpdateHonorsColumnGrantsAndVersion+memberMayReadOrganizationButCannotAdministerOrReadGlobalDirectory test`: 3 assertion failures, 0 errors/skips; login and CSRF succeeded, creation returned 404 instead of 201 before organization service/controller implementation.

## C2 Green / D1 Red

Organization HTTP C slice: 3 passed, 0 failures/errors/skips, including a genuine managed Hibernate UPDATE that respects immutable-column grants.
`-Dtest=OrganizationApiTest#ownerTransferRoleLimitsRemovalAndLeavePreserveOwnership test`: 1 assertion failure, 0 errors/skips (creation/login pass, role-change route 404 instead of 403). Role/removal/transfer/leave application behavior follows this Red.

## D Green and E Red

Organization SQL+HTTP regression: 11 passed. `ConcurrencyGuaranteesTest`: 7 passed, 0 failures/errors/skips after correcting an AssertJ generic-type compile issue (not Red). Scenarios observe actual PostgreSQL blocking and assert owner integrity at commit, transfer rollback, one-time reset and serialized resend/consume.

`-Dtest=InvitationFlowTest test`: 4 assertion failures, 0 errors/skips. Organizations and authenticated sessions work; invitation creation/administration routes return 404 before V006 and invitation services.

## E Green / F frontend Red

Invitation HTTP integration: 4 passed, 0 failures/errors/skips.
Frontend `npm test`: 3 existing passes, 2 behavioral failures, 0 errors/skips; /login and /register still rendered the foundation instead of access forms. Account/workspace UI follows this Red, reusing the M1 visual language. Full backend regression at this point: 62 tests, 60 passed, 2 assertion failures in M1 assumptions (expected one migration and no organization routes), no errors/skips. These expectations must move to the explicit M2 schema/API contract.

## Independent audit corrections — behavioral Red

`-Dtest=AbuseProtectionTest,SessionSecurityTest#closedTokenIsRejectedBeforeExpensiveEncodingAndConsumptionIsLimited,AvailabilityTest#sessionStoreOutageReturnsUnavailableAndNeverAuthorizes test`: 4 tests, 4 behavioral assertion failures, 0 errors/skips. IP-limited attempts allocated 35 email buckets instead of 30; inactive cleanup left expired rows; consumed-token replay invoked Argon2 encodings; session-store outage returned 500 instead of 503. The concrete cleanup signature was bootstrap-only before the Red. Fixes follow these recorded failures.

## Audit corrections: Green and further Red

Four audit regressions now pass: IP-first bounded allocation, cleanup of 500-row counter batches plus expired tokens/registries, obsolete-token rejection before encoding/consumption limits, and session-store outage normalized to a closed 503 problem response.

`InvitationFlowTest#unauthorizedOrganizationsCannotAllocateRateLimitNamespaces`: 1 behavioral assertion failure, 0 errors/skips; three unauthorized random organization IDs created counters. Correction authorizes before allocating and uses a fixed INVITE namespace, while retaining locked service revalidation.

Real M2 browser acceptance exposed account form state surviving verify→login navigation. `npm test` with the added transition regression reproduces the missing fresh email field before route-key correction. Initial Playwright launch before image build completion was an infrastructure sequencing error, not feature Red; subsequent ready-stack run found this real UI issue.

## Real proxy isolation Red

After a network-only test bootstrap (fixed private proxy address, unchanged forwarding behavior), `node scripts/verify-proxy.mjs` failed behaviorally: the second real client received 429 on its first attempt instead of its independent 401 budget. Two disposable client containers use different source addresses and send forged XFF values. Native trusted forwarding and Nginx header overwrite follow this Red. The runtime backend is not exposed to the host; only the explicitly addressed proxy is trusted.

## Additional contracts and test harness corrections

LocalDocumentationTest failed a behavioral schema assertion before distinct OrganizationView/InvitationView DTO names: nested records named View could collide in generated OpenAPI. Public Java DTO names are now explicit without changing JSON fields.

Frontend route regression first stopped on an overly exact accessible-name selector (the link includes an arrow); selector/API usage was corrected. The real ready-stack Playwright run remains the original behavioral Red for verify→login state retention. Final unit regression passes. Subsequent E2E assertions were scoped to the actual row containing email/name and role metadata, preserving their content requirement. Proxy cap checks allow one fixed-window boundary while still requiring the fresh client's full budget and eventual cap despite forged headers; direct SQL tests establish exact per-window counts.

## Documentation and principal correction evidence

Distinct DTO schemas: targeted LocalDocumentationTest Green after its missing-schema Red. Additional HTTP-doc Red then demonstrated a spurious required CSRF query parameter; corrected metadata hides the framework argument and records actual 201/204 statuses. Operation-level cookie/CSRF assertions were added before the documentation customizer. Whole normalized OpenAPI is compared to the committed snapshot; generator output is independently checked.

A corrupted stored principal produced 500 instead of required 401 in SessionSecurityTest#unrecognizedStoredPrincipalFailsClosedBeforeControllers (1 assertion failure, no errors/skips). Middleware now rejects unrecognized/unauthenticated principal types before controllers.

Ready-stack acceptance after route/selector corrections: Playwright 6 passed (desktop/mobile, actual Java/PostgreSQL/Mailpit), 0 failed/skipped. Real two-client proxy test PASS after forwarding correction. These will be repeated on the final reviewed revision.

## Verification resend UI Red

`npm test`: 7 passed, 1 behavioral failure, 0 errors/skips; /resend-verification had no access form. The screen now connects to the existing generic, limited Java endpoint without asking for a password. Generated TypeScript response types are derived from Java's committed schema, with record fields explicitly required in OpenAPI.

## Complete local regression before final review

`backend/mvnw -f backend/pom.xml -B -ntp spotless:apply verify`: 80 passed, 0 failures/errors/skips; full Java regression and formatter check passed. This includes populated M1→M2 upgrade and final normalized OpenAPI comparison without update mode.
Frontend configured format/lint/typecheck/tests/build all PASS; 8 tests passed, 0 failed/skipped. Frontend and generator audits: 0 vulnerabilities. Generated-contract check PASS. Complete runtime/image/E2E/CI and independent follow-up remain required; current focused green is not a merge claim.
