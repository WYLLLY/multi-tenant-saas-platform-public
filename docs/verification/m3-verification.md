# M3 verification

Scope: Multi-Tenant Core, Projects & Tasks. Base7cf360f (merged M2); branch feature/m3-projects-tasks; application revision d48dfd6cd049de3b5b971882c7644337bc84981d; targeted runtime security correction d609110 (no application/contract change). PR: previous private verification. M4 is not implemented or authorized.

## Result ledger

| Check | Status | Passed | Failed | Errors | Skipped |
|---|---|---:|---:|---:|---:|
| Complete Maven regression, formatting, package, ArchUnit and OpenAPI comparison | PASS | 115 | 0 | 0 | 0 |
| Frontend unit suite | PASS | 14 | 0 | 0 | 0 |
| Real Compose Playwright desktop/mobile M1–M3 regression | PASS | 8 | 0 | 0 | 0 |
| Proxy clients: independent IP budgets, forged forwarding headers | PASS | — | — | — | — |
| Frontend format/lint/typecheck/build | PASS | — | — | — | — |
| OpenAPI-generated TypeScript consistency | PASS | — | — | — | — |
| Frontend and generator npm audits | PASS | 0 vulnerabilities | 0 | 0 | 0 |
| Runtime-image vulnerability scans | PASS | 0 HIGH/CRITICAL | 0 | 0 | 0 |
| Full-history Gitleaks | PASS | 0 unclassified findings | 0 | 0 | 0 |
| actionlint, shellcheck, node syntax, git diff whitespace | PASS | — | — | — | — |
| Independent source review | PASS | See m3-review.md | 0 blockers | 0 | 0 |

Dashes denote non-counted checks, not skipped tests. No required local gate is skipped. CI is deliberately a separate final merge gate: all four jobs (backend, frontend, compose-e2e, secrets) must succeed on the final PR head including these reports. The PR/check record captures that later immutable SHA, run URL and merge outcome; this pre-merge source report does not infer future CI success. Initial source CI run: previous private verification.

## Executed commands and environment

Java21.0.13, checked-in Maven3.9.11 wrapper, Boot4.1.2 BOM; Node24.22.1/npm toolchain; PostgreSQL18.6, Docker/Compose on a dedicated disposable Docker context. Testcontainers uses its explicit socket and localhost override. Fixture administration is separate from direct app_web runtime assertions.

- Backend: `cd backend && ./mvnw -B -ntp verify` →115/0/0/0, Spotless/package pass. Backend remains unchanged from the reviewed98c88b8 regression.
- Frontend: `npm run format:check`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build` →all exit0;14/0/0/0. Build334.63kB JS (101.50kB gzip),17.75kB CSS; not a performance/capacity claim.
- `npm audit --audit-level=moderate` in frontend and tools/api-contract →0 vulnerabilities each. `npm --prefix tools/api-contract run check` →PASS complete generated-type comparison.
- `docker --context your-local-docker-context compose -f compose.yaml -f compose.local.yaml --profile dev up --build --wait --wait-timeout 180` →migration container exits0 and all services healthy; existing M2 volume upgraded throughV007/V008. Fresh/M1/M2 upgrades additionally run on disposable databases in Maven tests.
- `npm run test:e2e` →8/0/0/0, no API mocking; Java/PostgreSQL/Mailpit desktop/mobile. `DOCKER_CONTEXT=your-local-docker-context node scripts/verify-proxy.mjs` →two real disposable clients pass.
- Pinned Trivy scanner uses `image --scanners vuln --severity HIGH,CRITICAL --exit-code 1 --format json` on both runtime images →0 HIGH/CRITICAL. The frontend result uses a fresh scanner cache after correcting the CI finding described below; the unchanged backend also passed the fresh CI scan. Backend image ID sha256:107a6b254bf26b6fccf05f2f5638d12c664e0ba5246b41bd0ea35fa2a977203b; corrected frontend sha256:8d196cd91c3e120d23c89b85f41f55a1cddc3941328cf14a32fba042292f9b83.
- Pinned Gitleaks `git /repo --redact --no-banner --gitleaks-ignore-path /repo/.gitleaksignore` →full committed Git history (initial source scan:16 commits), no unclassified leak. Only the independently reviewed exact M2 historical synthetic-input fingerprint is classified; no broad exception added.
- actionlint, shellcheck scripts/*.sh, node --check scripts/verify-proxy.mjs and git diff --check →exit0.

Supplemental logs were retained outside the source snapshot. See m3-tdd.md and m3-review.md for recorded results.

## Guarantees demonstrated

Projects/collaborators and tasks use V007/V008 immediate tenant-composite references, strict JSON contracts, immutable scope mappings and restricted runtime grants. Owner/Admin manage all projects, Members access only collaborator projects. HTTP tests cover foreign UUIDs, wrong task parent, private projects, assignment rejection, search/pagination and genuine Hibernate writes under column grants. Dashboard tests verify exclusions, post-revocation zeros and UTC overdue behavior under a fixed non-UTC-zone Clock.

Six task concurrency tests observe lock waits without sleeps; they cover a single JPA winner for two equal versions, both archive/edit orders and revocation boundaries. Seven membership-revocation tests cover assignment cleanup including archives, same-user other-tenant preservation, self-leave, atomic audit rollback and both invitation-acceptance/removal orders. Existing M1/M2 regression retains identity/reset, ownership, SQL-grant/RLS/locking, pool-reset and outbox guarantees.

Frontend acceptance uses real accounts and email links, multiple organizations/roles, private denial, assignment, dashboard counters, two real editors producing409, retained drafts with confirmed reload, individual archives across project restoration, collaborator revocation/unassignment and tenant switching. Screenshot inspection and scrollWidth assertions cover desktop and390px mobile. This supplements, and does not replace, API/SQL authorization tests.

## Earlier failed attempts and limitations

Behavioral Red and intermediate application corrections are recorded in m3-tdd.md. Initial Playwright acceptance attempts failed on exact label selectors containing select/textarea content; accessible-role selectors corrected the test. One accidental relaunch with the old selectors was stopped. No application behavior was changed to satisfy those selector errors, and no test assertion was weakened. Final full suite passes. Root-vs-frontend working-directory tool errors were corrected; they are not behavioral Red.

No external SMTP provider, hosted staging, deployment, production HTTPS, backup restoration execution or load-capacity claim exists. Those M4 gates remain outstanding. RLS assumes a trusted server context; Java separately enforces project access. Local Docker images and npm audits are point-in-time evidence. Private GitHub Free does not enforce desired branch protections: user-authorized conditional merges use explicit final-head/review/check verification, never self-approval or admin bypass.


## CI security finding and corrective regression

Run42306318550 on reviewed d0a3b89 passed backend115, frontend14, secrets, all8 E2E and proxy checks. Its fresh runtime scanner correctly failed on one HIGH: musl-utils1.2.6-r2 / CVE-2026-107891, fixed in1.2.6-r3. The Alpine v3.24 official advisory database confirms the version: [Alpine secdb](https://secdb.alpinelinux.org/v3.24/main.json). Earlier cached local zero findings are superseded by this fresh result; both architectures' inventories retained musl-utils r2.

The targeted Dockerfile fix pins both musl and musl-utils to1.2.6-r3, preserves all previous security pins and USER101:101. Fresh-cache local scanning reproduces the old image's single HIGH, then returns zero for corrected image8d196cd. Nginx configuration and UID/GID are verified in the actual Compose network. Complete rebuilt-image Playwright8/0/0/0, frontend14/0/0/0 plus format/lint/types/build and the real two-client proxy check pass again. Separate fixture administration reset only local test-database REGISTER_IP/CONSUME_VERIFICATION_IP counters, with an example.test-only-user guard; no business data or runtime security control was changed. CI uses a fresh database.

Corrective execution logs were retained outside the source snapshot. Revalidate all four jobs on the public commit; an earlier failed run is not passing evidence.
