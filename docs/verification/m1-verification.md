# M1 verification and delivery

Date: 2026-11-06. Scope: Foundation & Infrastructure only.

## Results

| Gate | Result |
|---|---|
| Backend full regression, PostgreSQL 18.6 | PASS — 18 passed, 0 failed, 0 errors, 0 skipped |
| Backend Spotless and ArchUnit | PASS |
| Frontend Vitest | PASS — 3 passed, 0 failed, 0 skipped |
| Frontend formatting, ESLint, TypeScript, build | PASS |
| npm audit, moderate threshold | PASS — 0 vulnerabilities |
| Compose cold start and migration process | PASS |
| Final real Playwright desktop/mobile | PASS — 4 passed, 0 failed, 0 skipped |
| Final backend runtime Trivy | PASS — 0 HIGH/CRITICAL |
| Final frontend runtime Trivy | PASS — 0 HIGH/CRITICAL |
| Actionlint, ShellCheck, whitespace | PASS |
| Independent review | APPROVE; see m1-review.md |
| Code-head GitHub CI | PASS — run 42193051165 on 1b2ab48 |

Code-head CI: previous private verification
PR: previous private verification

The documentation checkpoint receives its own CI run before merge. GitHub remains the authoritative record of final PR-head checks and merge status; this report does not predeclare a merge.

## Reproduction and coverage

Use the README toolchain and Testcontainers environment, then `cd backend && ./mvnw -B -ntp verify`; frontend `npm run format:check`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build`, `npm audit --audit-level=moderate`; start Compose, then `npm run test:e2e`.

Runtime images are pinned by digest and security package version; scan with the workflow's pinned Trivy and HIGH/CRITICAL policy. Gitleaks scans full Git history with redaction. Runtime UID checks returned 10001 (Java) and 101 (Nginx). Local `.env` mode is 600 and ignored by Git; Docker context excludes secrets/build outputs.

TDD commands and Red outcomes are preserved in m1-tdd.md and commits preceding their implementation. API security/errors, validation, migrations, privileges, context/RLS mechanics, JPA/JDBC affinity, rollback, actual DB outage and real UI/API behavior are covered. Authentication/ownership/outbox concurrency is not applicable to M1 and remains M2; this report makes no claim that those features exist.

## GitHub governance limitation and authorization

GitHub returned HTTP 403 for protected branches on this private personal repository; the current plan does not enable this feature. No purchase or public repository transition was made, and no server-side protection is claimed.

After this limitation was disclosed, the user reiterated on 2026-11-06: resume, merge if all green, proceed through M2.F and merge if green, then M3 with independent review and full tests. The merging agent will enforce all CI/review/clean-diff gates manually under that renewed authorization. This procedural fallback is disclosed; it is not equivalent to server-enforced branch protection.

M4 is not authorized by that instruction. M1 does not expose identity, memberships, projects or tasks. The local Compose stack is not an Internet-ready production deployment.
