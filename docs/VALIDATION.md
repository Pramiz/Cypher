# CYPHER validation record

## Finalization verification - 9 December 2026

Environment: Windows, Oracle JDK 25.0.1, Maven compiler release target 21. Existing UI, API paths, default ports, database schema and console commands are retained.

| Executed check | Result |
| --- | --- |
| `scripts/build.ps1 test` after safety and startup fixes | 27 tests passed; 0 failures, 0 errors, 0 skipped |
| `scripts/build.ps1 clean verify` | Clean rebuild, all 27 tests and executable JAR packaging passed |
| `CryptoTest` | 4 passed |
| `DashboardTest` | 2 passed: authenticated HTTP workflows, origin restrictions, assets and chunked TCP file bridge |
| `FileTransferTest` | 9 passed: binary/empty/size-boundary transfer, integrity, authorization and cleanup |
| `PlatformTest` | 6 passed: multi-client messaging, reconnect, framing, replay and identity validation |
| `TransferSafetyTest` | 5 passed: owned-artifact cleanup, failed bind safety, exact integers, premature acknowledgment and concurrent quota |
| `StartupTest` | 1 passed: occupied HTTP port exits without leaving TCP workers running |
| `npm run lint` | JavaScript syntax check passed |
| `npm run build` | esbuild dashboard bundling passed |
| `npm ci --no-audit --no-fund` | Clean dependency install passed |
| `npm audit --audit-level=high` | Reported 0 known vulnerabilities at execution time |
| Frontend reference inspection | No missing literal UI IDs; all SVG assets parsed |
| Existing browser navigation | Authenticated Overview, Messaging/file controls and Encryption laboratory navigation inspected in the live page; no user messages/files sent during this check |
| Credential-pattern review | No high-confidence token/private-key patterns detected in tracked content or Git patch history; test fixture passwords are synthetic |
| Publication exclusions | Runtime data, environment files, private keys, tool installations, generated reports and root academic deliverables remain ignored |

Browser navigation inspection is distinct from the HTTP integration tests. The historical browser/device demonstrations below were recorded earlier and were not repeated as a full new visual/device matrix. No benchmark, penetration test or production audit is claimed.

The first finalization Linux CI attempt exposed a test fixture issue: all file tests used a one-second ready-file lifetime, so the 10 MiB transfer could expire on a slower runner. Normal transfers now use production timeouts; only the explicit expiration test creates a separate one-second server. Production limits and expiry behaviour are unchanged.

The documented `scripts/run.ps1` entry point was launched for the packaged build. The dashboard, stylesheet, JavaScript bundle, favicon and three logo assets returned HTTP 200; ports 8080 and 9090 listened on loopback. Remote CI status is verified separately in the release report.

## Historical feature and browser verification

Local validation: 9 December 2026, Windows, Java 21+ (Maven Java release target 21). The results below reflect executed checks, not performance or security certification.

| Check | Result |
| --- | --- |
| Maven `clean verify` with JUnit 5 | Passed: 21 tests, 0 failures, 0 errors |
| `CryptoTest` | 4 tests passed (AES-256-GCM, RSA-OAEP, PBKDF2, tamper rejection) |
| `PlatformTest` | 6 tests passed (TCP routing, 6 concurrent clients, reconnect, framing/replay/auth rejection) |
| `FileTransferTest` | 9 tests passed (multi-chunk binary roundtrip, empty file, 10 MiB max & >10 MiB rejection, SHA-256 mismatch, invalid chunk order, modified ciphertext, unauthorized access, path traversal/unsafe filenames, cancellation/disconnect/timeout temp cleanup, concurrent transfers + interleaved text messaging) |
| `DashboardTest` | 2 tests passed (HTTP auth/origin/lab + chunked `/api/file/*` upload/download/cancel over TCP with 32 KiB chunks and 403 cross-user rejection) |
| `npm run lint` | Passed JavaScript syntax check (`node --check frontend/app.js`) |
| `npm run build` | Passed esbuild bundling (`src/main/resources/web/app.js`) |
| Browser: redesigned UI verification (`1440x900` & `390x844`) | Passed: signed-out Overview with centered login card & disabled protected nav, failed-login error preserving username, staggered login reveal, session reload bypass, messaging/file-transfer/lab/logs navigation, logout reset, zero horizontal overflow, zero console errors |
| Browser: two-account demo (`http://localhost:8080` & `http://127.0.0.1:8080`) | Passed: `demo_alice` and `demo_bob` registered, signed in simultaneously, exchanged text message, uploaded and SHA-256-verified `cypher-demo.txt` (110 B), downloaded via `/api/file/download`, observed `Download completed` on both accounts, and signed out |

Limitations: the browser check used two local browser origins rather than an exhaustive mobile/device matrix. No load benchmark, penetration test, external security audit or production deployment validation was performed. CI is configured for Java 21 on Windows and Linux; consult GitHub Actions for its remote status.
