# CYPHER

**Secure Every Connection.**

A Java-based secure client-server communication platform using TCP sockets and modern cryptography. Built for the Computer Networks AAT: a working multithreaded client-server model, encrypted messages and acknowledgments, error handling, and observable networking behavior.

> Educational local application. The trusted Java server decrypts and re-encrypts messages for routing. CYPHER provides **encrypted client-server communication**, not end-to-end encryption.

## Problem and objectives

TCP provides reliable ordered delivery but does not encrypt application data. CYPHER demonstrates how framing, concurrent socket handling, authentication and authenticated encryption work together. Objectives are to protect messages in transit, detect tampering, route between authenticated clients, handle malformed/disconnected peers, and explain the tradeoffs through a working dashboard and tests.

## Features

- Registration/login with salted PBKDF2-HMAC-SHA256 password verification and expiring browser sessions.
- Real Java ServerSocket/Socket connections; up to 64 simultaneous sockets with bounded multithreaded handling.
- AES-256-GCM encrypted request/response frames, fresh nonces, replay sequence checks and RSA-3072 OAEP/SHA-256 session-key protection.
- Client-to-client text messaging and **encrypted file transfer** (up to `10 MiB`, `32 KiB` AES-256-GCM chunks, SHA-256 integrity verification) through a trusted server, with encrypted acknowledgments, timestamps, cancellation, and explicit recipient-disconnection errors.
- Live client counts, server state, message totals, transport failures, connection history and metadata-only SQLite logs. Counters start at zero on server restart; history persists.
- Encryption laboratory showing plaintext, nonce, ciphertext, recovered plaintext and an actual modified-tag rejection.
- Responsive dark-crimson dashboard, rounded panels, glass file controls and pointer-reactive background; Motion transitions and Anime.js topology activity, with reduced-motion support. Topology shows actual connections; animated dashes are illustrative, not a packet capture.
- Independent interactive Java CLI client for socket demonstrations.

## Architecture

```mermaid
flowchart LR
  B1[Browser session A] -->|localhost HTTP| H[Java dashboard bridge]
  B2[Browser session B] -->|localhost HTTP| H
  H --> A[Java TCP client A]
  H --> B[Java TCP client B]
  CLI[Java console client] <-->|Encrypted TCP| S[Java TCP server]
  A <-->|Encrypted TCP| S
  B <-->|Encrypted TCP| S
  S --> DB[(SQLite JDBC: accounts and metadata)]
```

Java implements TCP transport and session encryption. The browser uses Web Crypto only for the initial SHA-256 file digest; Java independently verifies file integrity. Every dashboard account connects through TcpClient to TcpServer over a real socket. The HTTP bridge runs in the same Java process and pins the server public key.

## Secure communication workflow

```mermaid
sequenceDiagram
  participant A as Java client A
  participant S as Java server
  participant B as Java client B
  S->>A: RSA public key (bridge verifies pin)
  A->>S: RSA-OAEP protected fresh AES session key
  A->>S: AES-GCM encrypted LOGIN and sequence
  S->>A: Encrypted authentication response
  Note over B,S: B performs its own handshake and login
  A->>S: Encrypted SEND(recipient, text)
  S->>S: Verify tag and sequence, decrypt, validate, enqueue
  S->>A: Encrypted inbox-acceptance acknowledgment
  B->>S: Encrypted POLL
  S->>B: Message encrypted with B's session key
  B->>B: Verify tag and recover plaintext
```

TCP uses four-byte big-endian lengths followed by at most 65,536 bytes. The first server frame contains an X.509-encoded RSA public key; the next client frame is its OAEP-wrapped 32-byte AES key. Subsequent frames contain `12-byte nonce || ciphertext || 16-byte GCM tag`. Decrypted UTF-8 JSON contains a strictly increasing `seq`. Operations: `REGISTER`, `LOGIN`, `SEND`, `POLL`, `STATUS`, `FILE_INIT`, `FILE_CHUNK`, `FILE_COMPLETE`, `FILE_CANCEL`, `FILE_GET_CHUNK`, `FILE_ACK`. The server sees plaintext while routing and stores temporary transfer files outside web assets (`tmp/transfers/`) until downloaded, cancelled, or expired. For dashboard file transfers, the browser uploads/downloads through the local Java HTTP bridge (`/api/file/*`), and every chunk traverses the real Java TCP socket between `TcpClient` and `TcpServer`. See [protocol details](docs/PROTOCOL.md).

## Technology stack

| Layer | Implementation |
| --- | --- |
| Runtime | JDK 21+, Java sockets, JCA/JCE, JDK HttpServer |
| Storage | SQLite via JDBC; prepared statements |
| Serialization | Gson |
| Verification | Maven, JUnit 5 |
| Dashboard | HTML/CSS/JavaScript, Motion, Anime.js |
| Asset build | Node.js 22+, npm, esbuild |

React/Vite were not present in the empty starting workspace. A lightweight bundled dashboard is served directly by Java; no separate frontend runtime is required.

## Project structure

```text
Cypher/
├── src/main/java/io/cypher/
│   ├── Main.java          # server entry point and interactive console client
│   ├── TcpServer.java     # concurrent server, authentication, routing
│   ├── TcpClient.java     # encrypted framed TCP client
│   ├── Crypto.java        # AES-GCM, RSA-OAEP, PBKDF2
│   ├── Wire.java          # bounded framing
│   ├── Store.java         # SQLite accounts and event metadata
│   └── Dashboard.java     # localhost HTTP API, sessions, static assets
├── src/main/resources/web/ # packaged UI, vector logo assets, and checked-in JS bundle
├── src/test/java/io/cypher/ # crypto, sockets and HTTP integration tests
├── frontend/app.js         # editable dashboard source
├── scripts/                # Windows build/run entry points
│   └── lib/Environment.ps1 # shared JDK discovery
├── docs/                   # index, architecture, protocol, audit, validation, AAT guide
├── .github/workflows/ci.yml # Java 21 Windows/Linux checks
├── pom.xml
└── package.json
```

`data/`, `.tools/`, `target/`, `tmp/`, `output/`, `.env` and private-key files are ignored. No default accounts or production credentials are supplied. Generated academic reports and local runtime data are preserved outside public Git history. See the [complete updated directory tree](docs/PROJECT-STRUCTURE.md).

## Install and run on Windows

Install **JDK 21 or later**. Set JAVA_HOME to its actual directory if auto-detection cannot find it. Build/run helpers share JDK detection through `scripts/lib/Environment.ps1`. The build helper downloads Maven 3.9.9 from Maven Central on first use and checks its published SHA-512 checksum. Internet access is required for initial dependencies.

```powershell
git clone https://github.com/Pramiz/Cypher.git
cd Cypher
.\scripts\build.ps1
.\scripts\run.ps1
```

If PowerShell's local policy blocks scripts, use an installed Maven and Java directly; no system policy changes are required:

```powershell
mvn clean verify
java --enable-native-access=ALL-UNNAMED -jar target/cypher-1.0.0.jar
```

Open **http://localhost:8080**. Create an account (username: 3-24 letters, numbers, underscores; password: 12-128 characters), then sign in. Open a private/incognito window or another browser profile, create a second account, and sign in there. Ordinary tabs share one session cookie, so use separate browser profiles for separate dashboard clients. Choose the other client in **Secure messaging** to send text messages or **Send a file over TCP** (up to 10 MiB): select a recipient and file, watch real-time progress based on TCP-acknowledged bytes, and click **Download** in the recipient's **Sent & received files** queue once the file arrives. Self-send is available for a one-client smoke test. Sign out before closing the browser to release the connection immediately.

Stop the server with Ctrl+C. The shutdown hook closes sockets, HTTP workers and JDBC storage.

### Run from VS Code

Use **File > Open Folder** to open the `Cypher` checkout, then **Terminal > New Terminal** with PowerShell. Run `./scripts/build.ps1` followed by `./scripts/run.ps1` in that terminal. Keep it open while using the dashboard; Ctrl+C stops your instance. An already-running background instance must be stopped before starting another on the same ports. Java extensions are optional for editing/debugging; no VS Code-specific build configuration is required.

### Run independent Java clients

Keep the server running, then open separate **interactive terminals**:

```powershell
java -jar target/cypher-1.0.0.jar client 9090
```

Enter the account name, hidden password, and registration choice when prompted. Commands:

```text
send another_user Hello from a real Java TCP client
poll
status
quit
```

Each username can have one active TCP login. The CLI requires a real terminal for hidden password entry, not piped input. Run `poll` periodically; idle TCP connections expire after 120 seconds. The dashboard polls automatically every two seconds.

### Configure ports/storage

```powershell
$env:CYPHER_TCP_PORT='9091'
$env:CYPHER_HTTP_PORT='8081'
$env:CYPHER_DB='data/demo.db'
.\scripts\run.ps1
```

Both listeners bind loopback only. `.env.example` documents placeholders, not runnable values; the concrete defaults are TCP 9090, HTTP 8080 and `data/cypher.db`. Java reads process environment variables and does not load `.env` files. If a port is busy, stop the owning application or choose another port.

### Edit/build the frontend

Node is needed only when changing dashboard JavaScript. The prebuilt bundle is included for Java-only builds.

```powershell
npm ci
npm run lint
npm run build
.\scripts\build.ps1
```

Stop Java before a clean rebuild (Windows locks the running JAR), then restart after rebuilding assets. Java serves the frontend on port 8080; there is no separate Vite server.

## Tests and validation

```powershell
.\scripts\build.ps1 clean verify
# Or with Maven installed:
mvn clean verify
npm run lint
npm run build
```

The finalization suite contains **27 JUnit tests** for cryptography, TCP routing, six concurrent clients, reconnects, malformed/replayed frames, authentication/origin controls, chunked binary transfer and authorization. Additional regressions cover transfer quota admission, exact integer validation, safe staging cleanup, premature acknowledgments and failed-startup resource cleanup. Test reports are generated in `target/surefire-reports/`. Frontend checks cover JavaScript syntax and esbuild bundling. See the [dated execution record](docs/VALIDATION.md) for results actually obtained; no throughput benchmark or production security certification is claimed.

CI is configured for Java 21 on Windows and Linux; its remote outcome must be checked separately from the local results.

## Screenshots

Screenshot placeholders (replace with genuine captures; no fabricated images are included):

| Capture | Suggested content |
| --- | --- |
| `docs/screenshots/overview.png` (not yet captured) | Two authenticated clients in topology |
| `docs/screenshots/messages.png` (not yet captured) | Sent acknowledgment and received plaintext |
| `docs/screenshots/lab.png` (not yet captured) | Ciphertext, recovered text, tamper rejection |
| `docs/screenshots/events.png` (not yet captured) | Connection/disconnection metadata |

## Security limitations

Read [SECURITY.md](SECURITY.md) before use. This is a trusted-server, local HTTP demonstration, without forward secrecy, remote certificate identity, durable messages or audited production hardening. Database metadata is visible to authenticated local users. Queued messages are lost on disconnect/restart; a poll drains the inbox. An acknowledgment means server inbox acceptance, not a read receipt. Do not send real sensitive information in the demo.

The file `DOWNLOADED` acknowledgment records verified retrieval by the Java client before the HTTP bridge can prove a browser disk save. Temporary payloads are server-readable until cleanup. See [architecture and route contracts](docs/ARCHITECTURE.md) for detailed boundaries and limits.

## Future enhancements

- TLS and authenticated persistent server identity for remote deployment.
- Per-direction keys, rekeying, a reviewed protocol and forward secrecy.
- Durable encrypted inboxes, idempotent retries and recipient-delivery receipts.
- Authorization for monitoring data, account recovery, MFA and global rate limits.
- Dependency scanning, metadata retention controls and additional accessibility/device testing.

## Academic documentation and contributors

The [AAT report guide](docs/AAT-REPORT-GUIDE.md) follows the supplied report headings and maps implementation evidence to the evaluation areas. Generated student reports remain local under ignored `output/`; personal academic identifiers are not duplicated into the public source release. Verify proposed task allocations and dates before submission. The [documentation index](docs/README.md) links the architecture, protocol, audit and validation records.

Repository owner: [Pramiz](https://github.com/Pramiz), verified through the connected GitHub account. No additional contributors are claimed. No license has been selected; no license grant is implied by public repository visibility.
