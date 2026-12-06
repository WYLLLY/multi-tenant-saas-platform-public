# Identity and session operations

Login reads a hash/epoch snapshot, verifies Argon2id outside the lock, then locks the user FOR UPDATE and revalidates that exact hash, epoch and security flags. A fresh authorization registry is inserted in the same transaction. Reset shares this lock and increments the epoch. Never attach a fresh epoch to credentials verified against an old hash.

HTTP state uses Spring Session JDBC. Authorization independently checks registry/principal/user/epoch binding, revocation, thirty-minute inactivity and twelve-hour absolute expiry on each request. Logout revokes before HTTP invalidation; logout-all and reset invalidate by epoch. A late HTTP-session write cannot resurrect authorization. Database/session-store failure returns a closed 503. Already-authorized work or responses in transit are not recalled.

Production requires `__Host-SESSION`, Secure, HttpOnly, SameSite=Lax, Path=/, no Domain. Local HTTP uses a distinct cookie. URL session IDs and browser storage for credentials/tokens are not used. Every mutation, including public account requests/login, requires the masked session CSRF token. Refresh it after login/logout. A 403 never triggers automatic mutation replay.

The configured public origin builds email links and validates mutation Origin headers. Links carry a fragment, removed by the SPA before sending the token in a POST body. Do not use Host to build identity links.

PostgreSQL counters persist across restarts. IP limits are evaluated first; blocked IPs cannot allocate new per-identity buckets. Invitation actions use a fixed namespace and check authorization before counter allocation. Login: 5/min/email and 30/min/IP; account issuance and consumption: 5/h/identity and 20/h/IP. HMAC keys pseudonymize email/token/IP values. Expired counters are purged in batches of 500. Expired tokens and expired/revoked registries retain at most seven days after expiry/revocation, then are cleaned in bounded batches; token cleanup uses the user lock.

The delivered proxy has a fixed private address on the dedicated Compose network. Only that address is trusted by Tomcat. Nginx overwrites X-Forwarded-For/Proto and removes Forwarded/X-Forwarded-Host. Direct untrusted headers are ignored. Changing network/proxy topology requires changing the explicit trust configuration and rerunning `node scripts/verify-proxy.mjs`.

For incidents, revoke through existing logout-all/reset flows. Operator-wide revocation or restoration must serialize user security changes and follow the closed restore procedure in the plan. Do not manually update registry epochs or extend expiry. No remote production operation is authorized by this runbook.
