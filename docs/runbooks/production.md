# Production delivery and incidents

## Configuration

Use Docker Compose2.24.4+, the pinned images, a fixed HTTPS origin and a real certificate/private key outside Git. Production includes no Mailpit. Provide PostgreSQL/web/migrator/mailer passwords, AUTH_RATE_LIMIT_KEY (256bit hex), EMAIL_ENCRYPTION_KEY (256bit hex), EMAIL_KEY_ID, EMAIL_FROM and SMTP_HOST/PORT/USERNAME/PASSWORD/STARTTLS/AUTH. Protect .env or supply configuration through the operator's secret system. The web environment lists only its own credentials; administrator credentials are reserved for the offline operator process.

Set PUBLIC_ORIGIN, TLS_CERT_FILE and TLS_KEY_FILE. The non-root proxy must be able to read its individual read-only certificate mounts; keep their parent directory private. Default HTTPS binding is loopback8443. A real deployment explicitly selects HTTPS_BIND_ADDRESS/HTTPS_PORT and controls firewall/DNS; no remote host is configured by this repository.

```sh
docker compose -f compose.yaml -f compose.production.yaml up --build --wait --wait-timeout 180
```

The migration service runs first and exits; Java never runs runtime DDL. HTTP development uses compose.local.yaml instead. Disposable HTTPS tests use init-test-tls.sh plus compose.https-test.yaml; their test CA is not a public certificate. Curl verifies that CA explicitly. Browser test contexts accept only the disposable certificate environment; this is not a public-chain verification claim.

## Manual release workflow

After an authorized merge, verify the source commit, clean tree, independent approval and four successful exact-head CI jobs. Build from that exact revision; retain the matching production proxy/Compose configuration. Tag images by that source commit and record actual image IDs/digests. For example, with APPROVED_SOURCE set to the reviewed full SHA:

```sh
export BACKEND_IMAGE="multi-tenant-saas-backend:$APPROVED_SOURCE"
export FRONTEND_IMAGE="multi-tenant-saas-frontend:$APPROVED_SOURCE"
export APP_VERSION="$APPROVED_SOURCE"
docker compose -f compose.yaml build
docker image inspect "$BACKEND_IMAGE" "$FRONTEND_IMAGE" --format '{{.Id}}'
```

Scan both produced images with the pinned CI scanner before use. A rebuild is a new image: record and scan its actual ID. Save/load artifacts on trusted private storage or use an explicitly authorized registry; this repository does not publish images automatically. Start the matching production Compose configuration only after the dedicated migration step succeeds. Verify HTTPS certificate, readiness, authentication and a permitted/forbidden tenant read. CI is verification; deployment remains an explicit operator action.

Rollback requires a previously verified matching code/proxy/config artifact and a compatible schema. M4 adds no functional migration; V001–V008 remain authoritative. Do not downgrade schema or bypass Flyway checks. If compatibility is uncertain, keep the proxy closed and use a forward correction or the quarantined restoration procedure. M3 was not a previously deployed production release, so no production rollback target is fabricated.

## Observability and incidents

Java HTTP logs use ECS JSON and template routes, not raw URLs or request bodies. Proxy access JSON contains method/status/duration/request ID, excluding paths, queries, cookies and headers. Some container startup messages remain infrastructure text. Never enable SQL bind values, request/response bodies or token logging for diagnosis.

Management port9090 is not published. Use a trusted internal operator client for /actuator/health/readiness, /actuator/health/liveness and /actuator/metrics. Public proxy routes expose only sanitized probe status; metrics/env/beans remain closed. Inspect http.server.requests for latency/errors, hikaricp.connections for pool use, saas.http.responses with four bounded outcome values (including CONFLICT), and saas.outbox.jobs with six fixed states. No user, tenant, email, task or token tags are emitted by custom metrics. Gauges return NaN during a DB outage rather than masking it as zero.

Readiness503 plus liveness200 points to unavailable DB connectivity, the infrastructure marker, missing/unsuccessful current migrations or missing required web schema/table/column/function grants. Readiness checks V001–V008 prerequisites without tenant scans or writes; it does not certify arbitrary catalog integrity or external SMTP delivery. Protect the deployment from traffic, inspect sanitized metrics/logs and restore connectivity before retrying ambiguous mutations. Pool acquisition is2s, SQL lock waits2s and statements10s on both runtime pools; proxy connect2s/read-send15s. SMTP connect5s/read-write10s remains outside SQL transactions. Do not disable security controls to diagnose availability.

For session/credential incidents use the identity runbook. For SMTP/key incidents use the email runbook. For backup recovery use recovery.md; normal Compose startup is never a substitute for recovery verification.
