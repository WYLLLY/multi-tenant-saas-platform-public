# November 2026 maintenance report

This maintenance review covers the Java and PostgreSQL backend, React workspace, and isolated HTTPS stack. The pull request runs Maven verification, frontend tests and build, OpenAPI contract checks, Playwright, the proxy checks, and the disposable backup and restoration drill. GitHub Actions records the results alongside image and secret scans.

GitHub returned HTTP 403 for repository rulesets on the current private plan. The repository uses pull requests, independent review and observed CI results as its maintenance procedure. GitHub's ability to enforce those checks on the default branch depends on plan support.

The Compose CI could not resolve the Ubuntu archive hosts from either the runtime build shell or the Docker download stage. The repository now includes the four official amd64 and arm64 packages for [Ubuntu apt 2.4.15ubuntu0.1](https://launchpad.net/ubuntu/+source/apt/2.4.15ubuntu0.1). Their SHA-256 values were checked against Jammy Security package indexes authenticated by the Ubuntu archive keyring. The Dockerfile verifies the selected archives and installs them offline, then checks both installed versions against [USN-8996-1](https://ubuntu.com/security/notices/USN-8996-1).

The HTTPS job installs the lockfile dependencies and Playwright's Chromium in separate bounded steps. It uses the system libraries shipped with the GitHub-hosted Ubuntu 24.04 runner. Both desktop and mobile browser projects remain part of the gate, followed by restoration, proxy verification, and the image scan.

The frontend image pins [Alpine libxslt 1.1.43-r4](https://pkgs.alpinelinux.org/package/v3.24/main/x86_64/libxslt), which replaces the version flagged by Trivy for CVE-2026-87636 and CVE-2026-9947. The HIGH and CRITICAL thresholds apply to both images.
