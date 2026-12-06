# M2 independent review

Status: **APPROVE — independent complete M2 source review at 8337930, extended to final delta 4c14598.**

The independent reviewer completed an interim read-only backend audit and returned REQUEST_CHANGES. It did not independently execute the interim tests while the parent was building.

## Confirmed findings and corrections

| Severity | Finding | Correction and regression |
|---|---|---|
| Medium | IP-limited requests still allocated per-email buckets; no bounded cleanup | IP-first evaluation; 500-row cleanup batches; AbuseProtectionTest Red then Green |
| Medium | Arbitrary invitation org IDs created fresh limiter namespaces before authorization | Authorize first, fixed INVITE namespace, revalidate under exclusive lock; InvitationFlowTest Red then Green |
| Medium | Closed/wrong-purpose token replay invoked Argon2 without consumption limits | Reject preliminary unusable/purpose mismatch before encoding, retain locked reread, limit consumption; counting-encoder Red then Green |
| Medium | Delivered proxy collapsed all clients into one IP allowance | Explicit private proxy trust, Nginx overwrite/strip, direct untrusted-header test and two real client containers; proxy Red then Green |
| Medium | Planned invitation races lacked deterministic evidence | Real accept/accept, accept/revoke and accept/resend tests with observed PostgreSQL waits; all pass |

The reviewer found coherent static mechanisms for the credential snapshot/user lock/session commit, tenant precheck/explicit lock/fresh rights, immediate membership key/deferred NO ACTION owner FK, restricted JPA updates and fenced outbox completion. These static observations were not substituted for execution.

Additional parent regressions fixed session-store 500→503, unknown stored principal 500→401, account route-state persistence, and explicit/unique OpenAPI schemas/security/status metadata. Final review must inspect these corrections and the complete M2 frontend, evidence and acceptance criteria.

## Independent final report

The reviewer independently executed Maven verify: 80 passed, 0 failed/errored/skipped, Spotless PASS; frontend tests: 8 passed, 0 failed/errored/skipped; frontend format/lint/typecheck/build and generated API contract consistency PASS. Read-only review covered M2.A–M2.F, all five corrected interim findings, final principal/store failure paths, migrations, concrete service/module boundaries, frontend, API contract and runbooks. No remaining confirmed blocking application defect was found.

The final delta review at 4c14598 confirmed the synthetic invalid-password finding classification, exact historical fingerprint only, explicit CI ignore path and unchanged backend/frontend runtime. Script syntax passed; the prior independent test results remained applicable. No rule/path/future finding was broadly suppressed.

The reviewer distinguished source approval from delivery gates. Parent subsequently completed final Playwright/proxy reruns, image scans, full history scan and exact-head CI, recorded in m2-verification.md. Independent execution logs were kept outside the published source archive.
