# CYPHER validation record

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
