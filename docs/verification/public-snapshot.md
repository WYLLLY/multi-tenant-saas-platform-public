# Public source snapshot

This checkout contains source and configuration, not the former Ubuntu binary
package copies or private Git history. The Linux backend image still checks
exact APT versions on both supported architectures. BuildKit fetches the four
architecture-specific inputs from the official Ubuntu Snapshot archive dated
2026-12-05 23:00 UTC and verifies SHA-256 before installation. Only the two
packages for the target architecture are fetched. A read-only stage mount
avoids storing the downloaded archives in a runtime layer.

The package hashes are unchanged from those authenticated against Ubuntu's
signed package indexes. Ubuntu's [archive integrity guidance][ubuntu] explains
the trust chain. The corresponding upstream package sources and provenance are
available through [Ubuntu's APT source package record][apt]. The repository
does not publish prebuilt runtime images. If you distribute a built image,
review the upstream packages' license requirements for your distribution.

The public GitHub Actions workflow runs the Maven/backend, frontend, HTTPS
Compose/Playwright, restoration, proxy, image-vulnerability and Git-secret
checks. Historic private runs are not evidence for this public commit; use a
successful run on its exact SHA.

[ubuntu]: https://documentation.ubuntu.com/security/software-integrity/archive-verification/
[apt]: https://launchpad.net/ubuntu/+source/apt/2.4.15ubuntu0.1
