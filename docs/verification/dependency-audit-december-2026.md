# December 2026 frontend dependency audit

## Scope and acceptance matrix

| Gate | Expected outcome |
| --- | --- |
| Full frontend npm audit, including development packages | Exit 0 at the existing CI threshold (`--audit-level=moderate`); no unresolved findings |
| Production frontend npm audit | No findings |
| Frozen install, frontend format/lint/typecheck/tests/build | Pass without changing the lockfile |
| Generated Java → TypeScript API contract and operations tests | Pass; generated output unchanged |
| Targeted Java verification | Architecture and request error contracts pass, as does build/format |
| Hosted repository CI | Full PostgreSQL/Maven, HTTPS browser, recovery, proxy, image and secrets gates evidenced separately |

No application, CI, database migration or deployment changes are part of this correction.

## Red: current advisory comparison

On 5 December 2026 the full frontend npm audit of baseline commit
`30239cf3759f8ede781352ebeb46f9b91501d86f` detected five advisories in
two transitive development packages:

- `cross-spawn@7.0.6` via ESLint ([GHSA-ghv9-86vm-4v8m](https://github.com/advisories/GHSA-ghv9-86vm-4v8m), [GHSA-m6qr-m48x-3xhh](https://github.com/advisories/GHSA-m6qr-m48x-3xhh), [GHSA-w3gc-668g-rf8f](https://github.com/advisories/GHSA-w3gc-668g-rf8f)).
- `minimatch@11.0.1` via ESLint and TypeScript ESLint ([GHSA-cf2h-pxjq-68xw](https://github.com/advisories/GHSA-cf2h-pxjq-68xw), [GHSA-c859-jr93-m5j4](https://github.com/advisories/GHSA-c859-jr93-m5j4)).

The `npm audit --json` dependency graph reported ten affected package
entries (one critical and nine high), including eight transitive
metavulnerability entries. The baseline runtime-only npm audit reported
zero. These are dependency advisories, not demonstrated application
exposure. No exploit was exercised.

## Green: targeted lockfile refresh

`cross-spawn` is pinned to 7.1.1 and `minimatch` to 11.0.10 for their
affected ranges. The intermediate `minimatch@11.0.8` removed the original
findings but was still covered by the low-severity
[GHSA-3924-r96c-gp9w](https://github.com/advisories/GHSA-3924-r96c-gp9w);
11.0.10 closes that advisory too. These are the only two resolved package
versions that changed. npm also refreshed peer metadata. No runtime
dependency versions, product source or defenses changed.

Checks on macOS ARM64, Node 24.22.1 / npm 11.19.1, Java 21.0.13.1:

| Command or gate | Result |
| --- | --- |
| `npm ci --no-fund` in `frontend` | PASS, frozen lockfile SHA-256 unchanged |
| `npm audit --audit-level=moderate` and `npm audit --omit=dev --audit-level=moderate` | PASS, both report zero findings |
| `npm run format:check`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build` | PASS, 20 tests passed, zero failed/skipped |
| Frozen install, npm audit and generated contract check in `tools/api-contract` | PASS, zero dependency findings and no contract changes |
| `node --test scripts/operations.test.mjs` | PASS, five passed, zero failed/skipped |
| `./mvnw -o -B -ntp -Dtest=ArchitectureTest,DatabaseFailureFilterTest,ErrorContractTest verify` in `backend` | PASS, eight passed, zero failed/skipped; packaging and Spotless pass |
| Live PostgreSQL/Testcontainers, HTTPS Playwright, restoration, proxy, image/history scans | Not run locally; verify the existing full GitHub Actions workflow on the pull request SHA before merging |

A dated npm registry result is not proof of future advisory status.

## Hosted build follow-up: Alpine package availability

The first PR HTTPS job (prior private verification) stopped before E2E in the frontend runtime stage: Alpine
no longer selected `libexpat=2.10.0-r0`, independently of the frontend
npm lockfile. The failure named `2.11.0-r0` as the available provider of
the library expected by fontconfig. The pinned nginx manifest and its
AMD64 and ARM64 base layers confirm Alpine 3.24.2 with the official
v3.24 package branch.

The seven exact runtime package pins were checked against the official
[v3.24 x86_64](https://dl-cdn.alpinelinux.org/alpine/v3.24/main/x86_64/APKINDEX.tar.gz)
and [v3.24 aarch64](https://dl-cdn.alpinelinux.org/alpine/v3.24/main/aarch64/APKINDEX.tar.gz)
indexes. The check failed on only libexpat with the original Dockerfile;
all seven pins and the required library capability matched after changing
libexpat to `2.11.0-r0`. The base image digest, other package pins, runtime
user, and image scan policy are unchanged. This check is not a Docker
build or runtime scan; the full hosted HTTPS and image gates must pass
for this revised commit before merging.

## Hosted image gate follow-up: NGINX and BusyBox freshness

The next HTTPS job (prior private verification)
built both application containers, passed browser and restoration checks,
and scanned both application runtime images. The backend scan reported no
high or critical findings. The NGINX/Alpine image reported four critical
and five high entries: six NGINX advisories with Alpine's minimum fixed
version `1.30.7-r0`, and one BusyBox advisory across three installed
subpackages, fixed at `1.37.0-r32`. The current stable unprivileged Alpine
image tag still resolves to the original digest with NGINX `1.30.6-r1`.
Changing only that tag would not remediate this image.

Keep the base digest, last seven package pins, CPU architectures and
non-root runtime user unchanged. Install the stock NGINX stable
`1.30.8-r1` package and its four matching dynamic module packages through
the [NGINX stable Alpine repository](https://nginx.org/packages/alpine/v3.24/main/)
using the base image's NGINX APK signing key. The temporary repository
argument leaves the image's configured repositories unchanged. Pin
`busybox`, `busybox-binsh` and `ssl_client` to `1.37.0-r32` from the
existing official Alpine main repository. No packages, scan severities,
findings or required workflow steps were removed or suppressed.

The original Dockerfile fails the exact-pin regression; the revised file
resolves all fifteen expected package name/version pairs in the official
x86_64 and aarch64 indexes. All four NGINX modules require the same
`nginx-r1.30.8` capability provided by the pinned NGINX upstream package.
This is package and ABI evidence, not a local Docker or vulnerability
scan. The existing hosted E2E, disposable restore, proxy checks and
both application image scans must pass on the corrected SHA.
