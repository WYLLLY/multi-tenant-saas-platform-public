# Threat model

Protected assets: organization/project/task data, membership/owner authority, credentials and session grants, identity/invitation tokens, encrypted email payloads and recovery evidence. Attackers include anonymous clients, foreign sites, authenticated Members and users belonging to a different organization. Failures include concurrent reset/revocation, SMTP uncertainty, database outages and stale backups.

| Threat or failure | Mechanism | Executed coverage |
|---|---|---|
| IDOR / tenant escape | Server context, FORCE RLS, restricted grants, composite FKs, explicit project visibility | OrganizationSqlTest, ProjectSchemaTest, TaskSchemaTest, API/isolation tests |
| Silent overwrite / stale permission | Expected versions; organization lock and fresh rights; atomic cleanup | TaskConcurrencyTest, ConcurrencyGuaranteesTest, MembershipRevocationTest |
| Old password racing reset | Exact verified snapshot reread under shared user security lock | SessionSecurityTest exact two-order and rollback scenarios |
| CSRF/session theft/fixation | Same-origin TLS, Host cookie, server CSRF, origin check, registry/principal/epoch binding | SessionSecurityTest and real HTTPS Playwright |
| Browser state crossing identities/tenants | Scoped keys, aborts, keyed local state and actor purge | WorkspaceIsolation.test.tsx and delayed-real-response/same-browser E2E |
| Forged proxy headers | One explicitly trusted proxy; overwritten forwarding headers | ProxyHeaderTest and two real isolated proxy clients |
| Resource exhaustion | Body/header/pagination bounds, pool/SQL/socket/proxy timeouts, persistent IP/account counters | ProductionHardeningTest, RuntimeTimeoutTest, AbuseProtectionTest and HTTPS tests |
| XSS/framing/data caching | Text-only rendering, CSP without inline/eval, framing/referrer policies, no-store | HTTP/HTTPS header checks, hostile text and browser assertions |
| SMTP crash/duplicate/stale worker | Atomic encrypted outbox, lease fencing, retry/expiry and terminal erasure | OutboxWorkerTest, account/invitation and real SMTP E2E |
| Restored grants/tokens/permissions | Durable NOLOGIN quarantine, closed proxy, invalidation, external approved complete evidence and verified release | RecoveryRestoreTest with real pg_dump/pg_restore and operator CLI |
| Restored catalog escalation | Bidirectional runtime-role membership ban; admin-attribute ban; exact logical catalog validation | Role/policy/grant/CHECK/FK/index/trigger/function regression cases |

Trust boundaries: PostgreSQL RLS assumes a trustworthy server context and least-privileged credentials. It does not defend a completely compromised backend or database administrator. Operator credentials, backup integrity/provenance and independently reviewed external access evidence are trusted recovery inputs; a checksum alone is not authentication. Runtime never receives operator or migration credentials.

A backup does not establish current permissions. If current identities/organization/project sets or ACL proof cannot be reconciled, recovery stays closed. All restored users must recover credentials; unverified accounts require email proof. Already-authorized requests and responses in transit cannot be recalled. Lost post-backup business changes/audit cannot be invented. SMTP can deliver a duplicate accepted message; an invalidated link still authorizes nothing. Audit is append-only to the application, not inviolable against a DBA.

No billing/SSO/MFA/uploads/rich HTML/realtime features are claimed. No external staging, internet deployment, production traffic capacity or independent certification is implied by local verification.
