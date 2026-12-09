# CYPHER security

CYPHER is an educational, loopback-only secure client-server demonstration. It is not a production messenger and does not provide end-to-end encryption.

## Trust boundary

The browser talks to the Java HTTP bridge on localhost. The bridge creates a real Java TCP client for each authenticated session. The Java server decrypts messages and routes them through a bounded memory inbox; each receiving client obtains them over its own encrypted channel. The trusted server and bridge can read plaintext in memory.

The HTTP dashboard uses plain HTTP restricted to loopback. Never expose it through a proxy, port forward or public bind without adding HTTPS, Secure cookies, production session management, authorization and a threat-model review. Host and Origin validation, JSON-only POST endpoints, SameSite=Strict and HttpOnly cookies mitigate browser-origin attacks. The development cookie deliberately omits Secure for localhost HTTP.

## Implemented controls

- AES-256-GCM; fresh random 96-bit nonce per frame; 128-bit authentication tag. Invalid tags terminate the TCP session. Keys are unique per connection and held only in memory.
- RSA-3072 OAEP with SHA-256 for both the digest and MGF1. The bridge pins the in-process server's public key. Key pairs regenerate each server restart.
- The console demo is loopback-only and does not pin the server key. It assumes a trusted local host; it is not safe against an attacker impersonating the local server. Remote deployment requires authenticated server identity (prefer established TLS).
- Monotonically increasing per-direction encrypted sequence fields reject replay and out-of-order application frames. A connection uses one session AES key in both directions with independent random nonces; this is an educational protocol, not a reviewed standard.
- Salted PBKDF2-HMAC-SHA256, 210,000 iterations, 256-bit hash, 16-byte random salt; constant-time hash comparison. Usernames and passwords are length-limited; prepared statements prevent SQL injection.
- HTTP authentication throttled to 15 attempts per minute per loopback address; TCP authentication limited to five attempts per connection. Raw TCP reconnects can bypass this local limit: global throttling is future work.
- 64 concurrent TCP sockets, bounded frame sizes (64 KiB), 15-second handshake/auth timeout and 120-second authenticated idle timeout; inboxes hold at most 100 messages each.
- One active TCP login per username. Browser session tokens use 256 random bits and expire after one hour; logout closes the TCP connection. Sessions are memory-only.
- SQLite stores usernames, password verifiers and event metadata. No message bodies, file contents, or crypto keys are stored in SQLite. Temporary file payloads are server-readable on disk outside SQLite until cleanup. Metadata includes participants, byte counts, and timestamps; protect local data with OS access controls.
- Encrypted file transfers are bounded to `10 MiB` per file (`32 KiB` chunks), 16 active/pending transfers, 2 concurrent uploads per user, and `128 MiB` total temporary storage. Every transfer is verified with SHA-256 and authorized by authenticated username (`sender` for upload, `recipient` for download, either for cancellation).
- Supplied filenames are never used as filesystem paths. Temporary files are stored outside publicly served web assets (`tmp/transfers/<uuid>.part` and `.bin`), and cleaned up after verified Java retrieval, cancellation, upload timeout (120s), ready-file expiration (600s), applicable peer disconnect, and server restart/shutdown. Startup/shutdown sweeps target only UUID-named transfer artifacts and preserve unrelated files. A failed second TCP bind cannot purge the active server's staging. Download `Content-Disposition` filenames are sanitized, `X-Content-Type-Options: nosniff` is enforced, and files are never executed or auto-opened.
- Transfer admission checks and insertion are serialized to enforce quotas across concurrent socket workers. Numeric sizes/indices/offsets reject fractional or out-of-range values; premature transfer acknowledgments are rejected.
- CSP, anti-framing and MIME-sniffing headers. User-provided text and filenames are inserted using textContent rather than HTML.

## Limits

There is no forward secrecy, certificate infrastructure, encrypted database, audited protocol, durable delivery, read receipt, password reset, MFA or per-user log isolation. All authenticated local users can see monitoring metadata. Polling drains the memory inbox; a lost HTTP response can lose messages. Server acceptance does not guarantee recipient display. Disconnect/restart discards queued messages. Random nonces have a finite collision probability; this demo has no long-lived key rotation policy.

`DOWNLOADED` records verified retrieval by the receiving Java client. The acknowledgment precedes the HTTP response's delivery to the browser, so it does not prove that the browser saved the file or that the recipient opened it. No malware scanning is implemented.

Java strings and garbage-collected memory cannot guarantee erasure of passwords/plaintext. The database is not automatically pruned. Back up and delete local data according to your own retention needs. Dependency versions are pinned for reproducibility; review upstream advisories before deploying.

## Reporting a vulnerability

Do not include secrets, personal data or exploit payloads in a public issue. Contact the repository owner through an available private GitHub channel, or use GitHub private vulnerability reporting if it has been enabled. No private reporting address has been configured or invented here.
