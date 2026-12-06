# Closed backup and recovery

These commands operate only on the dedicated multi-tenant-saas project/cluster. Set the explicit DOCKER_CONTEXT. They are privileged offline operator actions, never HTTP features. Never test a restore against a shared or unexplained database. The automated drill uses its own disposable PostgreSQL container.

## Backup and external evidence

Create a private destination directory and run:

```sh
node scripts/operations.mjs backup /private/backup/saas.dump
node scripts/operations.mjs snapshot /private/evidence/current-access.json
```

The custom pg_dump archive has a separate completion-time/SHA256 receipt. The snapshot must be newer than the completed backup and independently reviewed against authoritative current access records, not extracted from the backup itself. It includes user epochs/verification state, all organization owner/membership roles, project scopes/collaborators and a logical security-catalog fingerprint. The snapshot contains no credentials, token hashes or recoverable email payloads. Files are created privately without overwriting existing backups/proofs.

Move verified backups to encrypted off-host storage, keep credentials/encryption keys separate, and test restoration regularly. A digest detects mismatched bytes; it does not authenticate an attacker-controlled archive or prove that an access snapshot is current. Record operator identity, review and approved proof digest outside the restored database. If authoritative evidence is unavailable, remain closed.

## Restore and reconcile

Set OPERATOR_ACK_PROJECT=multi-tenant-saas. Supply the reviewed snapshot digest as APPROVED_PROOF_SHA:

```sh
node scripts/operations.mjs restore /private/backup/saas.dump /private/evidence/current-access.json "$APPROVED_PROOF_SHA"
```

The script validates archive/proof receipts, stops frontend/backend (including the in-process mailer), sets app_web/app_mailer NOLOGIN, terminates their connections and verifies quarantine before pg_restore. Global role LOGIN state is outside a database-only dump and persists through restore. Unexpected runtime memberships in either direction or privileged attributes refuse the operation. A crash or failure does not reopen roles or proxy.

The separate Java administrator CLI verifies the exact restored user/org/project set, owner membership and complete ACL evidence. Its serializable transaction replaces all restored user credentials with unrecoverable random-password hashes, advances epochs beyond snapshot/restored values, forces reset, preserves the stricter verification state, deletes authorization/HTTP sessions, revokes pending identity/invitation tokens and cancels every restored email while erasing ciphertext/nonces/key references. It reconciles owners/memberships/project ACLs, clears invalid assignments with version increments and validates the deferred owner FK at commit.

The security fingerprint checks runtime attributes, schema/table owners and RLS, policies, column structure/grants, PK/FK/unique/CHECK constraints, unique/partial indexes, triggers, functions and database privileges. Equivalent PostgreSQL dump casts are narrowly canonicalized only for CHECK string-literal arrays with proven final text[] type. Function/default text and other SQL stay verbatim. Catalog mismatches are not automatically repaired or accepted.

All sanitization, ACL changes and a proof/backup-bound receipt commit together. Late failure rolls back and leaves quarantine. Administrator credentials are read only by an ephemeral read-only operator container; proof travels over stdin. They are absent from the web runtime. Reconcile success deliberately leaves the application stopped and roles NOLOGIN.

## Verify and reopen

Review the reconciliation result and all external evidence. Configure the complete production HTTPS/SMTP environment and run the separate verified release:

```sh
node scripts/operations.mjs release /private/backup/saas.dump /private/evidence/current-access.json "$APPROVED_PROOF_SHA"
```

Release rechecks quarantine, proof/catalog/receipt, exact owner/ACL state and absence of restored sessions/tokens/payloads before enabling LOGIN. Only then does the script start the matching production services and wait for health. For the disposable local TLS fixture only, set SAAS_LOCAL_HTTPS=1. Never manually enable roles to bypass a failed release check.

Old passwords, sessions, reset/invitation links and email generations cannot authorize access. Verified users request a fresh reset; unverified users request email verification first. Successful consumption clears must_reset_password and advances the epoch atomically. Verify one allowed and one revoked tenant operation after recovery.

## Limits

RPO is the last verified backup for business data, including task/archive/history changes; post-backup business facts are not reconstructed. Security reconciliation needs trustworthy newer external evidence and operator validation. Missing post-backup identities/projects or conflicting catalog definitions stop release; choose a newer backup or perform a reviewed reconciliation rather than inventing records. No production RTO is claimed from a disposable local drill. Root/operator compromise, malicious backups and missing external authority are outside the recovery guarantee.
