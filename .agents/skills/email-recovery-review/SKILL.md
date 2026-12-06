---
name: email-recovery-review
description: Review Project 4 transactional email outbox, invitation delivery, encrypted payloads, retry leases and secure backup restoration.
---

# Email Delivery and Recovery Review

Read repository-root AGENTS.md and docs/technical-plan.md sections 5.4, 6 and 11. Scope to the requested delivery/recovery behavior. Do not contact real recipients, rotate live keys, restore shared databases or change production during review.

## Durable delivery

Follow token/invitation and outbox creation through one transaction. Encryption/preparation failure rolls back both. Validation uses hashes; delivery copies are authenticated-encrypted with unique nonces and external keys. Check logs, backups, key IDs, terminal erasure and retention.

Trace claim/commit → SMTP outside transaction → conditional completion. Check SKIP LOCKED, lease expiry, attempt fencing, restart, permanent/transient errors and exhausted/expired retries. Mailer accesses only its queue and cannot read business tables. SENT means SMTP acceptance, not receipt or reading.

Exercise with disposable PostgreSQL/Mailpit or a controlled transport boundary:

- Crash before claim commit: no durable claim or partial business state.
- Crash after claim: expiry permits recovery.
- SMTP acceptance then crash: duplicate possible; token remains single-use.
- Lease stolen then old worker completes: stale result cannot overwrite current state.
- Expiry/consumption/revocation/replacement during delivery: old links cannot authorize; no new attempt after expiry.
- Manual resend: invalidate old generation and cancel pending/in-progress work atomically before publishing replacement.

Use plan retry/expiry limits. No exactly-once or recall promise. Distinguish mocked transport failures from real persistence/lease evidence.

## Restoration

Keep proxy closed and app/mailer stopped. Before reopening: invalidate restored sessions/pending tokens, cancel restored emails and erase payloads, require password reset, and reconcile ownership/ACLs against sufficient independent evidence. Without reconciliation the application stays closed.

Test backup → password/access changes and token use → restore. Old hashes, tokens and sessions must not regain access; restored outbox must not dispatch stale messages. Verify reset/verification and reopening only after reconciliation. State recovery-point and external-key limitations; never invent lost authorization history.

## Output

PASS / FAIL / SKIPPED by guarantee, commands and failure points, duplicate/loss limitations and blockers. Findings need location, concrete crash/interleaving, impact and required regression. Static runbook review is not a restoration drill. Do not implement fixes in review-only scope.
