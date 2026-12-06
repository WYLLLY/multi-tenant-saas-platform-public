# M4 independent review

Reviewer: separate authorized subagent `/root/m4_independent_review`, read-only. Final source verdict **APPROVE** for a94bc491360c862bf10c25818c1dcbc9ef2b7f5d. No unresolved actionable correctness/security finding. This is independent agent review, not a fabricated GitHub approval or certification.

Scope: plan M4 and complete diff from9e087cd; HTTP bounds/headers, cookies/CSRF/origin, private observability, React actor/tenant transitions, grants/RLS and ownership interaction, offline CLI, logical security catalog, quarantine/release, Node operator orchestration, CI restore drill, migration path and runbooks.

## Findings and corrections

- High: restoration previously omitted relevant security catalog drift. Regression tests now reject modified grants/policies/constraints, unique/partial indexes, triggers and changed function SQL. Equivalence normalization is restricted to proven equivalent CHECK text-array casts.
- High: NOLOGIN alone did not prevent another LOGIN role from SET ROLE app_web. A real PostgreSQL regression demonstrates the escalation; preflight and reconciliation reject runtime memberships in both directions before restore/release.
- Medium: identity/runtime SQL lacked bounded statement/lock timeouts. Both actual runtime pools now configure10s statements and2s lock waits; tests observe a blocked login and actual pg_blocking_pids before asserting the bounded failure.
- Low: security-model.md still called HTTPS/restoration unimplemented. The final follow-up corrects it and links current evidence/runbooks.

All were corrected within M4, with behavioral regression Red before runtime changes and follow-up review. No existing assertion or control was removed.

## Independently executed checks

| Check | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|
| Full Maven verify on runtime revision d3f2480 |137|0|0|0|
| Frontend Vitest |20|0|0|0|
| Operator boundary tests |5|0|0|0|

Spotless/package, frontend formatting/lint/typecheck/build, generated API contract, actionlint, ShellCheck, Node syntax and whitespace: PASS. Operator tests were also rerun from CI's frontend working directory after the final import.meta.url correction. The a94bc49 follow-up contains only test path/transport and documentation changes; its complete diff was reviewed. Two earlier reviewer attempts failed infrastructure/socket setup; they are not behavioral failures or Red evidence.

## Limits and merge gate

The standalone production-origin guard test has no valid direct Red: its first fixture omitted an unrelated encryption key. The encompassing HTTP increment did have3 valid behavioral Reds before application changes and no separate origin increment was declared. The reviewer considers that increment-level gate met; this report does not claim per-assertion Red evidence that does not exist.

The reviewer did not independently run Playwright or destructively restore the local Compose volume. Parent execution and exact-head CI provide those checks; local persistent data is preserved. Approval of source/local checks does not imply image scans, exact-head CI, deployment or post-merge global verification. All required external checks must be successful before the user-authorized conditional merge. A fresh reviewer and complete regression are required after merge.

## Runtime outage correction follow-up

CI subsequently exposed a distinct transaction-start exception during quarantine. The existing real restore assertion received500 rather than503; access remained closed. Focused2-test Red:1 passed/1 failed/0 errors/0 skipped. The minimal3-line filter correction recognizes CannotCreateTransactionException in the cause chain while preserving unrelated exceptions and committed responses. Focused restore/filter tests13 PASS; complete parent Maven regression139 passed/0 failed/0 errors/0 skipped. Frontend20/operator5 and full static/build/contract checks rerun PASS. Revision6ae202b contains that correction and its durable evidence. Final reviewer binding and exact-head CI are available in PR4; prior source approval alone is not substituted for this follow-up.

## Retained test-pool recovery follow-up

The final CI run correctly returns503 under quarantine, then exposes a test-only pool-reconnect race on release:138 passed/1 failed because retained Hikari still returns503 before availability recovers. The reviewer approves an observable SELECT1 readiness barrier through app_web before unchanged one-shot401 assertions at both verified/unverified release sites. It models the operator wrapper's real service restart/readiness gate, never retries authorization and fails on bounded timeout. Parent full139-test regression passes after correction; final-head CI remains required. Runtime source is unchanged from6ae202b.
