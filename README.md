# Workspace — Multi-Tenant SaaS Platform

A Java 21/Spring Boot modular monolith for a B2B workspace. M1 provides the foundation; M2 implements verified accounts, cookie sessions, organizations, ownership, memberships, invitations and durable email. M3 adds isolated projects, collaborators, versioned tasks, assignment, archives and a dashboard. M4 adds HTTPS delivery, bounded HTTP/SQL work, internal observability and verified closed recovery. No external deployment is implied.

## Start locally

Requirements: Docker Engine with Compose v2+, Git and OpenSSL.

```sh
./scripts/init-local-env.sh
docker compose -f compose.yaml -f compose.local.yaml --profile dev up --build --wait --wait-timeout 180
```

Open [Workspace](http://127.0.0.1:4173) and [Mailpit](http://127.0.0.1:8025). Open `/` or `/register`: enter email/name, use the captured verification email to choose a password, sign in and create an organization. Owners/Admins can invite teammates from **People & invitations**. Invitees must register/verify and sign in with the matching email before accepting. Verification resend and password recovery use generic limited endpoints; no automatic login after token use.

Use **Projects** to create a project, add organization members as collaborators and manage tasks. Members see only projects shared with them; Owner/Admin management spans the organization. Task conflicts preserve unsaved edits until an explicit reload. Project restoration preserves individually archived tasks. **Overview** reports only accessible active work.

The initializer adds missing random keys/credentials to a mode-600 ignored `.env` and preserves existing values. PostgreSQL is not published; the frontend binds to loopback. This HTTP override uses a distinct local cookie. Base Compose retains production secure-cookie settings; Use the production HTTPS configuration below for secure delivery. Use the configured origin exactly. With another port, set `WEB_PORT`, `PUBLIC_ORIGIN` and `E2E_BASE_URL` consistently.

For Colima on macOS, prefix Docker commands with `DOCKER_CONTEXT=your-local-docker-context`. Tests use the dedicated VM:

```sh
export DOCKER_HOST="unix://$HOME/.colima/multi-tenant-saas/docker.sock"
export TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock
export TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1
```

The private Compose subnet is 172.29.4.0/24; the sole trusted proxy is 172.29.4.10. Do not reuse a conflicting subnet. A topology change requires matching Tomcat trust configuration and proxy tests. Only Nginx establishes the forwarded client address; user-supplied forwarding headers cannot select rate-limit buckets.

## Verify

Host tools: Java 21, Node 24.22.1 and Docker. Maven comes from the checked-in wrapper.

```sh
cd backend
./mvnw -B -ntp verify
```

```sh
cd frontend
npm ci --no-fund
npm audit --audit-level=moderate
npm run format:check
npm run lint
npm run typecheck
npm test
npm run build
npx playwright install chromium
npm run test:e2e
```

From the repository root, with Compose ready:

```sh
node scripts/verify-proxy.mjs
npm ci --prefix tools/api-contract --no-fund
npm audit --prefix tools/api-contract --audit-level=moderate
npm --prefix tools/api-contract run check
```

Playwright exercises real Java/PostgreSQL/Mailpit on desktop/mobile. Identity traces are disabled to avoid storing credentials/links. The proxy test uses two disposable clients and scoped technical-counter fixtures; it does not modify business data.

## API contract

The local Java profile exposes the OpenAPI JSON at `/v3/api-docs` directly on the backend; production disables these endpoints. The delivered static contract is [docs/openapi.json](docs/openapi.json). Java tests compare its complete normalized structure; generated TypeScript response types are checked independently and used by the UI. The isolated generator pins its TypeScript 5 peer without changing the frontend TypeScript 6 toolchain.

For an intentional API change: run `./mvnw -B -ntp -Dtest=LocalDocumentationTest -Dapi.contract.update=true test` in backend, copy normalized `backend/target/openapi-generated.json` to `docs/openapi.json`, run `npm --prefix tools/api-contract run generate`, inspect the contract diff, then run full verification without the update flag. The update flag is never used by CI.

Login is form-encoded; other mutations use JSON. Obtain a CSRF token from GET `/api/v1/auth/csrf`, send X-CSRF-TOKEN and refresh after login/logout. Cookie-only sessions, generic account-email replies, sanitized problem responses and expectedVersion conflicts are part of the contract. No automatic mutation replay after CSRF/network ambiguity.

## Persistence and boundaries

Flyway V001–V008 own schema changes; Hibernate validates only. Compose runs migration separately before web startup. The web process has app_web and the internal worker has app_mailer credentials; migration credentials are absent from web. Direct role tests cover grants/RLS/locks; real commit tests cover owner constraints. JPA persistence stays internal to organizations, projects and tasks and is checked by ArchUnit.

`TenantTransactionExecutor` establishes transaction-local context; `OrganizationService` performs membership checks, explicit organization locks and fresh authorization. RLS isolates tenants; Java enforces RBAC. Refer to [the security model](docs/security-model.md), [session runbook](docs/runbooks/identity-sessions.md) and [email runbook](docs/runbooks/email-delivery.md) for mechanisms and limits.

`docker compose down` preserves data. `docker compose down -v` destroys this project's local PostgreSQL volume; use it only for intentional disposable-data recreation. Role initialization runs only on an empty database directory. Changing `.env` does not rotate existing database role passwords. Backups do not establish current permissions; restoration stays closed until the plan's security reconciliation procedure is complete. The M4 drill executes real pg_dump/pg_restore on a dedicated disposable database, including current owner/ACL reconciliation and mandatory credential recovery.

## Workflow and evidence

Four milestones remain defined in [the French technical plan](docs/technical-plan.md). M2.A–M2.F are internal increments in one milestone/PR. [AGENTS.md](AGENTS.md) defines TDD, review and scope. Durable Red/Green and verification reports live in `docs/verification/`. The [whole-project audit](docs/verification/global-audit.md) records the fresh post-merge review and readiness correction.

CI checks backend regression/formatting, frontend audit/lint/types/tests/build, OpenAPI/types consistency, real Compose E2E, proxy isolation, runtime-image vulnerabilities and Git-history secrets. CI does not deploy or publish images. Private GitHub Free does not enforce the desired branch protection here; the user-authorized exception uses explicit manual review/check/head verification before each conditional merge. Green CI is not evidence of server-enforced protection.


## HTTPS, recovery and release

Production: [production runbook](docs/runbooks/production.md). Set a fixed PUBLIC_ORIGIN, external SMTP and certificate/key paths, then use compose.yaml + compose.production.yaml. Only the TLS proxy is published; Java/DB/management stay internal. Migration is a separate process and M4 adds no functional schema change.

For the disposable local TLS fixture:

```sh
./scripts/init-test-tls.sh
export PUBLIC_ORIGIN=https://127.0.0.1:8443 SMTP_HOST=mailpit
export TLS_CERT_FILE="$PWD/.local/tls/certificate.pem" TLS_KEY_FILE="$PWD/.local/tls/private.key"
docker compose -f compose.yaml -f compose.production.yaml -f compose.https-test.yaml --profile dev up --build --wait --wait-timeout 180
curl -fLsS --cacert .local/tls/ca.pem "$PUBLIC_ORIGIN/actuator/health/readiness"
E2E_HTTPS=1 E2E_BASE_URL="$PUBLIC_ORIGIN" npm --prefix frontend run test:e2e
PROXY_TEST_BASE_URL=https://frontend:8443 PROXY_TEST_CA_FILE="$PWD/.local/tls/ca.pem" node scripts/verify-proxy.mjs
node --test scripts/operations.test.mjs
```

The browser's disposable-certificate exception is scoped to E2E_HTTPS; curl separately verifies the exact CA/hostname. It is not a substitute for real production certificate validation. HTTPS CI exercises all business journeys and cookie/CSRF/origin/header checks on desktop/mobile; it does not silently skip them.

[Closed recovery](docs/runbooks/recovery.md) uses a separate administrator CLI. Never restore this development volume casually: its data is persistent. Automated restoration tests use an isolated disposable PostgreSQL container. After restore, old credentials/sessions/tokens/emails cannot authorize access; release requires complete newer independently reviewed identity/owner/ACL evidence and catalog integrity. Unknown evidence stays quarantined. Backups require protected encrypted off-host storage and separate keys.

[Architecture/ERD](docs/architecture.md), [RBAC](docs/rbac.md), [threat model](docs/threat-model.md) and runbooks document the delivered controls and their limits. Manual releases use exact reviewed source revisions, immutable image IDs/digests, the dedicated migration step and explicit verification; no registry publication or deployment runs automatically.

Task lists use live offset pagination. Concurrent writes can move an item
between pages, and each request applies current access rights. Email retention
runs as a separate limited pass outside the claim transaction. Spring's default
scheduler runs these callbacks serially, so a slow pass can delay the next poll.
The public image verifies the exact Ubuntu artifacts whether the snapshot or the
official archive supplies them.
