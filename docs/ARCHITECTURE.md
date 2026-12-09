# CYPHER architecture and contracts

## Components and entry points

`io.cypher.Main` starts both loopback listeners: Java TCP on 9090 and HTTP on 8080. Environment variables `CYPHER_TCP_PORT`, `CYPHER_HTTP_PORT` and `CYPHER_DB` override the defaults. `Main client <port>` retains the interactive console workflow. The Windows build/run helpers share JDK discovery through `scripts/lib/Environment.ps1` and do not modify persistent system settings.

The browser uses the local HTTP dashboard and its session cookie. `Dashboard` owns one `TcpClient` per authenticated session; the TCP client exchanges encrypted framed commands with `TcpServer`. Java performs AES-GCM and RSA operations. Browser Web Crypto calculates the file's initial SHA-256 digest; the Java server and receiving Java client independently verify file digests.

```mermaid
flowchart LR
    Browser[Browser controls and file selection] -->|localhost HTTP| Bridge[Dashboard and session-owned TcpClient]
    Console[Interactive Java console client] <-->|encrypted TCP| Server[TcpServer]
    Bridge <-->|encrypted TCP| Server
    Server --> Store[Store / SQLite: verifiers and event metadata]
    Server --> Temp[Temporary UUID transfer artifacts]
```

All Java packages and resource paths follow Maven conventions. The editable frontend and checked-in generated bundle are deliberately separate; the bundle is not redundant code to delete.

## HTTP contract

| Route | Access / method | Existing operation |
| --- | --- | --- |
| `/`, `/style.css`, `/app.js`, `/favicon.svg`, `/assets/cypher-*.svg` | Public GET; explicit asset allowlist | Packaged dashboard assets |
| `/api/register`, `/api/login` | Same-origin JSON POST | Account access through TCP |
| `/api/logout` | Authenticated JSON POST | Close owned TCP connection and clear cookie |
| `/api/state` | Authenticated JSON POST | TCP POLL plus counters and event metadata |
| `/api/send` | Authenticated JSON POST | TCP SEND |
| `/api/lab` | Authenticated JSON POST | Java encryption / recovery / tag-tamper demonstration |
| `/api/file/init`, `/api/file/complete`, `/api/file/cancel` | Authenticated JSON POST | TCP file lifecycle commands |
| `/api/file/chunk?id=...&index=...` | Authenticated octet-stream POST | One bounded TCP FILE_CHUNK |
| `/api/file/download?id=...` | Authenticated GET | Recipient-only TCP retrieval and digest verification |

Host/Origin validation, CSP, HttpOnly/SameSite cookies, size validation and backend ownership checks remain in place. Section navigation is frontend state, not a separate set of URL routes. Signed-out visitors see the overview and access card; protected information remains behind authentication.

## Storage

`Store` initializes `users(name PRIMARY KEY, salt, hash)` and `events(id PRIMARY KEY, at, kind, actor, detail)` using SQLite JDBC. The schema is unchanged. Prepared statements handle supplied values. Password hashes are salted PBKDF2 verifiers; message/file bodies and session keys are not stored in SQLite.

File payloads are temporarily server-readable under `tmp/transfers/<uuid>.part` or `.bin`. Only UUID-shaped artifacts with those suffixes are eligible for startup/shutdown sweep; unrelated files are preserved. A failed second TCP bind must not sweep storage owned by the running service. The directory is dedicated runtime staging, not a location for user documents.

## Limits and lifecycle

| Resource | Existing bound |
| --- | --- |
| TCP workers / accepted connections | 64 |
| Frame size | 65,536 bytes |
| Message text | 4096 Java string code units |
| Text inbox | 100 items per peer |
| File size / chunk size | 10 MiB / 32 KiB |
| Active/pending transfers | 16 globally; 2 uploading per sender |
| Temporary storage reservations | 128 MiB |
| Upload inactivity / ready-file lifetime | 120 seconds / 600 seconds |
| Handshake/auth / authenticated TCP idle timeout | 15 seconds / 120 seconds |
| Browser session lifetime | 1 hour |

Transfer admission is serialized so concurrent initializations cannot bypass capacity checks. Numeric sizes, offsets and indices require exact signed 64-bit integers. Receipt/download acknowledgments are accepted only after upload completion. Valid clients and existing successful request/response contracts are preserved.

## Delivery semantics and limitations

Text acknowledgment means acceptance into the recipient's in-memory inbox. POLL drains it; this is not durable delivery or a read receipt. Recipient file receipt means the file offer was polled. `DOWNLOADED` means the Java client completed verified retrieval and acknowledged it; it occurs before the HTTP bridge can prove a browser saved the file to disk. The browser may still fail or cancel the download.

The trusted server decrypts traffic and files; this is not end-to-end encryption. Local HTTP, random GCM nonces, shared per-connection AES key directionality, CLI identity assumptions and the absence of forward secrecy are documented in [SECURITY.md](../SECURITY.md). Finalization does not introduce a new encryption protocol or public network listener.
