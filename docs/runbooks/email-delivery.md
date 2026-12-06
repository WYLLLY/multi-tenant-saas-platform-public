# Durable email delivery

M2 uses one in-process scheduler and PostgreSQL, not a message broker. Production SMTP and encryption credentials are external configuration. Local/test mail is captured by Mailpit; SENT means SMTP acceptance, not receipt or reading.

## Transaction and lease protocol

Identity issuance takes the user lock; invitation operations take the organization lock. Token/business changes, cancellation and AES-256-GCM enqueue commit together. Only hashes authorize actions. The temporary recoverable link is encrypted with a unique 12-byte nonce, a key ID and an external 256-bit key. The runtime web role cannot SELECT ciphertext.

The mailer has a separate internal pool authenticated as app_mailer and cannot read business tables. It claims with SKIP LOCKED, assigns an attempt UUID and a two-minute lease, then commits before SMTP. Socket connection timeout is five seconds; read/write timeouts are ten seconds. Completion requires the same attempt UUID and PROCESSING state. Expired leases can be reclaimed. A cancelled or replaced generation cannot be revived by late completion.

Six attempts maximum: immediate, then 1 minute, 5 minutes, 15 minutes, 1 hour and 6 hours. No new send begins after expiry. Authentication/permanent SMTP 5xx failures are terminal; transient failures retry. Missing/wrong keys or authenticated decryption failure close delivery. Payload, nonce and key ID are erased in every terminal state. Terminal metadata is purged after seven days.

Crash after remote SMTP acceptance can cause duplicate mail. Cancellation cannot recall an in-flight message. Old links are invalidated atomically on replacement; tokens remain single-use.

## Recovery procedure

1. Keep the same external key and key ID across application restarts. Check sanitized queue metadata, SMTP connectivity and provider status; never print payloads or tokens.
2. For transient failure, let the persisted backoff/lease protocol resume. Do not reset attempts or bypass expiry manually.
3. For FAILED/EXPIRED delivery, use the limited identity resend/forgot flow or an authorized invitation resend. These create a fresh generation and invalidate old links atomically.
4. If a key is missing, restore it from its separate protected backup before restarting delivery. This minimal implementation has one active key. To rotate it, stop issuance/delivery, drain or cancel old pending generations, change the external key/key ID together, restart and request fresh generations. It does not support a historical keyring.
5. A database restore remains quarantined. Restored sessions/tokens/outbox must be invalidated, payloads erased and ownership/ACLs reconciled before reopening, as specified in the technical plan. The executed restoration drill belongs to M4; M2 does not claim it has run.

Local HTTP stack: `docker compose -f compose.yaml -f compose.local.yaml --profile dev up --build --wait`. Mailpit UI: http://127.0.0.1:8025. Never route this capture service to real recipients.
