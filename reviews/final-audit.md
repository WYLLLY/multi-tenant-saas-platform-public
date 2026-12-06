# Multi-Tenant SaaS — remediation audit

**Date** 2026-11-14
**Base** `2cdf753c40a68f6530add0e9517956d354478bee`
**Verdict** **APPROVE WITH CHANGES** for the local portfolio release

| Severity | Evidence, impact and resolution |
| --- | --- |
| Medium | The email outbox sampled a volatile timestamp repeatedly within one update. PostgreSQL could reject an inconsistent state and sensitive-payload combination at expiry. The retry finalization now uses one statement timestamp. Lease fencing is unchanged. A deterministic PostgreSQL boundary case failed on the old code and passed after the patch. |
| Low | Private GitHub `main` returned `protected: false`. The branch-protection endpoint returned HTTP 403 on the current plan. Required review and CI still depend on the maintainer until supported rules can be enabled. |

| Check | Result | Evidence |
| --- | --- | --- |
| Maintained suites | PASS | 154 Maven cases against PostgreSQL/Testcontainers, 20 Vitest cases, 5 operator-script cases and 12 Playwright cases on the full fresh rerun. Total 191 passed, 0 failed and 0 skipped on the accepted runs. |
| Playwright first pass | FAIL | 11 passed and one mobile task-flow case timed out. The clean full rerun passed all 12. Preserve the initial failure for flake tracking. |
| Docker, proxy and recovery | PASS | Full-stack HTTPS, proxy limits, database restart, backup and quarantined restore, verified reopening, and fresh local Mailpit password reset. |
| Static and supply chain | PASS | Maven verification including Spotless, frontend formatting/lint/types/build, npm audit, redacted Gitleaks diff scan. The two built app image scans returned zero High or Critical results. |
| Required GitHub main protection | FAIL | A required plan control remains unenforced. |
| Hosted CI for these edits, production SMTP and hosted deployment | SKIPPED | PostgreSQL, HTTPS and SMTP evidence used disposable local services. |

Portfolio use supports RLS with tenant-isolation and revocation tests, transactional email handling and a demonstrable recovery workflow. The repository is Java/Spring with a TypeScript frontend.
