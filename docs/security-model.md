# Security model

The API establishes identity through a server-side cookie session and an independent authorization registry. Tenant identifiers supplied by the caller are untrusted.

For ordinary tenant work: transaction-local actor/tenant → targeted membership precheck → explicit organization SHARE/UPDATE lock → fresh membership/owner read → application authorization → DTO materialization → commit. Context cannot be switched inside an existing transaction. JPA and JDBC share one connection. OSIV/shared/query caches are disabled.

RLS is ENABLED and FORCED on organizations, memberships, audit, invitations, projects, collaborators and tasks. The runtime is a direct app_web login with no role inheritance, ownership or BYPASSRLS. Policies constrain the current tenant and require actor context. Discovery allows only the actor's memberships/associated organizations and gives no UPDATE-policy exception for locks. Invitation prelookup additionally requires the exact server-established hash and verified recipient email; acceptance rechecks under the organization lock. Membership policies do not recursively query organizations.

RLS assumes a trusted backend context. It is not a defense against complete server/database credential compromise. Java enforces roles and project visibility. FK checks can see beyond RLS; errors are sanitized.

Owner is derived only from organizations.owner_user_id. Memberships store ADMIN/MEMBER. The composite membership PK is immediate; only fk_org_owner is DEFERRABLE INITIALLY DEFERRED, with NO ACTION. The same user may own multiple organizations. Owner transfer, roles, removal and departure serialize with the organization UPDATE lock; rights are reread after waiting. Owner must transfer before leaving.

Audit is append-only for app_web and committed with the mutation. It is not tamper-proof against a DBA. No API returns password hashes, token hashes, registry IDs, encryption payloads or keys.

Verification maps to OrganizationSqlTest, OrganizationApiTest, ConcurrencyGuaranteesTest, InvitationFlowTest, SessionSecurityTest, OutboxWorkerTest, AbuseProtectionTest, ProxyHeaderTest and actual Compose Playwright/proxy-client tests. Reports distinguish independently executed review from inspected parent results. M3 adds ProjectSchemaTest, ProjectApiTest, TaskSchemaTest, TaskApiTest, TaskConcurrencyTest, MembershipRevocationTest and DashboardTest. M4 adds ProductionHardeningTest, ObservabilityTest, RuntimeTimeoutTest, RecoveryRestoreTest and HTTPS browser checks. See [production delivery](runbooks/production.md), [closed recovery](runbooks/recovery.md) and [M4 evidence](verification/m4-tdd.md) for the delivered mechanisms, executed tests and limitations.


## Project/task access and revocation

Each child relation includes organization scope in its immediate composite FK. An assignment references (organization, project, user) in project_members, including Owner/Admin users: organization role alone cannot satisfy assignment. Immutable scope columns are excluded from UPDATE grants and ORM writes; hard deletion is unavailable to app_web. Projects/tasks have optimistic versions, expectedVersion checks and sanitized409 conflicts. Search escapes wildcard literals and sorting is allowlisted with UUID tie-breaks.

Ordinary task work holds the organization SHARE lock through fresh visibility checks and commit. Membership/collaborator changes and archive/restore acquire organization UPDATE immediately. All paths lock organization before project/task; membership cleanup locks affected projects in UUID order. Removal clears assignments, increments task versions, deletes collaboration links, revokes matching pending invitations and records audit in the same transaction, including archived resources. A previously issued invitation cannot recreate removed access. The same user's other tenant remains unaffected.

RLS is the tenant boundary, not project authorization: explicit Java checks restrict Members to collaborator projects before child/list/detail operations. Lists, collaborators and the dashboard enforce the same visibility. The dashboard uses a single SQL statement snapshot, excludes both archive levels and defines overdue as unfinished with due date before the injected Clock's UTC date.

Browser query keys include user, organization, resource and filters. Identity transitions clear query state; tenant route changes use distinct keys, abortable fetches and keyed editor state. No optimistic permission decision authorizes a mutation. HTTP failures are displayed without automatic mutation replay. Conflicting edits keep local form values and require an explicit reload before replacing them.
