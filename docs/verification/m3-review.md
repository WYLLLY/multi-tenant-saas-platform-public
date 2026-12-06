# M3 independent review

Reviewer: independent agent m3_independent_review, read-only; implementation author did not approve their own PR. Scope: merged M2 base7cf360f through immutable M3 source d48dfd6cd049de3b5b971882c7644337bc84981d. User explicitly authorized independent review and conditional merge. M4 was excluded.

## Decision

**APPROVE source**, conditional on remaining delivery checks and exact-head CI. No confirmed blocking finding remains. This report records source approval; GitHub's PR check rollup is authoritative for the later delivery/merge gate.

| Independently executed check | Status | Passed | Failed | Errors | Skipped |
|---|---|---:|---:|---:|---:|
| Backend regression at98c88b8; backend/contract unchanged at final source | PASS | 115 | 0 | 0 | 0 |
| Final frontend unit suite | PASS | 14 | 0 | 0 | 0 |
| Real mobile M3 acceptance atd48dfd6 | PASS | 1 | 0 | 0 | 0 |
| Frontend format, lint, typecheck and production build | PASS | — | — | — | — |

Backend execution initially lacked sandbox Docker access. That environment run is not counted as behavioral failure or passing evidence; the authorized Docker-enabled rerun completed115/0/0/0. No implementation or contract files were edited by the reviewer. The reviewer inspected the parent's full8/0/0/0 desktop/mobile E2E evidence, source and screenshots; that full suite is not mislabeled independently executed.

## Inspected guarantees

- Real app_web grants, forced RLS, immutable scope columns, immediate composite FK targets and upgrade paths; tenant context shares the JPA/JDBC transaction.
- Java project visibility/RBAC before child/list access; safe search/sort/pagination; no private-project or foreign-tenant counters.
- Organization SHARE work vs exclusive access/lifecycle changes, fresh rights after waits, stable lock order and deterministic observed-wait tests.
- Genuine JPA version conflicts, partial task fields, collaborator-only assignment, atomic cleanup/version increment including archives, and rollback/audit behavior.
- Pending invitations cannot recreate removed membership; both acceptance/removal orders and same-user other-tenant preservation.
- Single-statement dashboard, accessible active work only, explicit injected-clock UTC date.
- User/tenant/filter cache keys, abort signals, keyed editor state, no automatic mutation replay, retained409 draft with explicit reload, paged collaborator options, archived read-only UI, escaped text and native dialog semantics.

The independent mobile runtime scenario exercised verification/invitation, private denial, assignment, counters, two real editors conflicting, draft/reload, both archive levels, revocation/unassignment and tenant switch.

## Evidence and limits

Independent checks used the repository Maven wrapper and frontend scripts, including a serial Playwright run of the mobile work-flow suite. Only test results, not workstation artifacts, are included here.

Later changes limited to verification documents require a delta review confirming source/contract identity. A source change requires targeted tests and follow-up review. No deployment, production HTTPS, restoration drill or production-capacity claim is made.

## Runtime CVE follow-up

Independent security-fix review APPROVE at d609110. Final source CI had found HIGH CVE-2026-107891 in musl-utils r2; that failed scan is retained as Red, not excluded. The reviewer independently inspected the official Alpine v3.24 secdb and fresh Red/Green JSON inventories: old f350 has musl-utils r2/one HIGH; corrected8d196c has both musl and musl-utils1.2.6-r3/zero HIGH or CRITICAL.

The reviewer independently probed the actual Compose frontend image: ID matches corrected8d196c, UID/GID101, both installed packages r3, nginx -t passes on the real network. The Dockerfile preserves all previous package fixes and the non-root runtime. Rebuilt full8/0/0/0 E2E and proxy logs were inspected as parent-executed evidence. Java/TypeScript application and contract sources are unchanged. No confirmed finding remains; approval still requires final report-only delta review and four successful exact-head CI jobs.
