---
name: identity-session-review
description: Review Project 4 login and reset races, cookie sessions, CSRF, revocation and concurrent identity-token rotation.
---

# Identity and Session Review

Read repository-root AGENTS.md and docs/technical-plan.md section 5 and 9.3. Inspect actual Spring Security integration and transaction boundaries. Stay read-only during a review-only request. Separate documentary review from implementation evidence.

## Login/reset linearization

Trace the exact hash/securityVersion snapshot verified by Argon2id. After verification outside the lock, login locks users FOR UPDATE, reads fresh DB state, compares that hash/version and all flags, and creates a new auth_sessions in the same transaction. Authenticated HTTP success follows commit.

Reject a new epoch attached to old credentials, stale first-level JPA entities, registry creation outside the transaction, or automatic retry with the newer epoch. Reset, logout-all and other security-version changes share the user lock. Follow user → token/registry → outbox; no organization → security-user inversion.

Require plan section 9.3: suspend old-password login immediately after successful hash verification, commit a real reset elsewhere, resume and assert 401, no new registry and no protected access. Also test login-first/reset-blocked order, delayed cookie response and reset rollback. Mock-only tests do not prove race safety.

## Session and HTTP

- Every login creates a fresh registry bound to userId/principal/version. A→B cannot inherit authorization. Registry failure cannot publish success.
- Protected requests check binding, account epoch, registry revocation, idle and absolute expiry. DB failure closes access. Stale session persistence cannot revive revocation.
- Logout revokes before invalidation; reset/logout-all invalidate via epoch. Do not claim cancellation of already-authorized requests.
- Verify rotation, SecurityContext persistence, cookie-only transport, production __Host-SESSION, distinct local cookie and trusted proxy handling.
- CSRF covers login/logout/public mutations as well as authenticated writes. Exercise token retrieval, masked-token handling, refresh after login/logout and rejection without automatic mutation replay. SameSite/CORS do not replace CSRF.

## Tokens and abuse

Identity-token rotation/consumption serializes under user lock with immediate partial uniqueness on PENDING (user_id, purpose). Revalidate after locking; close expired state before replacement. Test resend/resend, resend/consume, reset/reset. Re-registration cannot replace existing credentials.

Inspect entropy/hash/expiry/single-use, generic replies, persistent atomic rate limits and secret-free logs. Use email-recovery-review when delivery changes are in scope. Check verification and must_reset_password after restoration. Do not add JWT, an identity provider or device-management scope as a fix.

## Output

Findings require severity, location, exact event order, outcome, missing regression and minimal correction. Report executed commands and unexecuted scenarios explicitly. A successful HTTP response does not establish safe session creation; green units do not establish concurrency safety.
