# CYPHER AAT1 report guide

Working title: **CYPHER: Secure Client-Server Communication and Cryptography Platform**

This guide aligns evidence with the supplied CNE AAT1 report format. It is not a completed student submission. Fill verified student names/USNs, real team contributions, actual dates, captures and instructor-requested changes before submitting. The attached format is reference material, not an instruction to invent academic evidence.

The generated local report is preserved in ignored `output/pdf/`. This public guide intentionally leaves student identifiers blank. Its original test evidence is historical; use [VALIDATION.md](VALIDATION.md) for the current suite.

## Students team

1. Name / USN: **to be supplied by the team**.
2. Name / USN: **to be supplied by the team**.

## Table of contents / area of application

Use the numbered headings below. Application: local secure messaging and demonstration of cryptographic integrity in a TCP client-server network.

## 1. Application of Computer Networks knowledge

Explain connection-oriented TCP, ServerSocket accepting connections, Socket clients, loopback addressing, server port 9090 and dashboard port 8080, length-prefixed application framing, streams, concurrency, timeouts and resource cleanup. Distinguish reliable transport from encryption and application-level acknowledgments. Cite implementation paths from the README.

## 2. Communication model, protocol and cryptographic method

### 2.1 Model/protocol

Central multithreaded Java TCP server with authenticated clients. A local HTTP bridge provides dashboard access while preserving the actual Java TCP communication path.

### 2.2 Cryptographic method

RSA-3072 OAEP with SHA-256 protects per-connection AES-256 keys. AES-GCM protects and authenticates message frames. PBKDF2 verifies passwords without storing plaintext. Use README diagrams and `docs/PROTOCOL.md`.

### 2.3 Justification

TCP simplifies ordered reliable streams; explicit framing separates application messages. AES-GCM combines encryption with tamper detection. RSA avoids sending the AES key in cleartext, but requires trusted server identity. State the localhost identity assumptions and trusted-server limitation precisely.

## 3. Project and team plan / Gantt chart

Record the actual development period and responsible members. Suggested work packages: requirements, protocol/crypto, sockets/routing, persistence/auth, dashboard, validation, documentation and demonstration. Create the Gantt chart only after dates and assignments are verified. Do not present this suggestion as completed teamwork evidence.

## 4. Design / algorithms

### 4.1 Client

Connect with timeout; validate server identity where pinned; generate AES key; protect it with RSA; encrypt framed requests with sequence; verify/decrypt responses; display safe errors; close resources. Browser client polls every two seconds; console client polls manually.

### 4.2 Server

Accept bounded sockets; send public key; unwrap key; verify/decrypt framed commands; authenticate; register peer; validate recipient; enqueue message or manage chunked `FILE_INIT`/`FILE_CHUNK`/`FILE_COMPLETE`/`FILE_GET_CHUNK`/`FILE_ACK`/`FILE_CANCEL` transfers with SHA-256 verification and temporary disk cleanup; encrypt acknowledgment; drain recipient inbox on POLL; remove peer and clean up active transfers on socket closure. Include the two README diagrams and discuss exception paths.

## 5. Tools / APIs

Java ServerSocket, Socket, DataInputStream, DataOutputStream, ExecutorService, SecureRandom, Cipher, KeyGenerator, KeyPairGenerator, GCMParameterSpec, OAEPParameterSpec, SecretKeyFactory, JDBC prepared statements, SQLite, Gson, HttpServer, Maven, JUnit 5, Motion, Anime.js and esbuild.

## 6. Client and server code

Explain selected excerpts from `TcpClient.java`, `TcpServer.java`, `Wire.java` and `Crypto.java`. Include account/session and JDBC evidence as appropriate. Explain code in your own words; do not replace understanding with a raw repository dump.

## 7. Results / screenshots

Capture two authenticated clients, sender acknowledgment, recipient recovery, disconnect/reconnect, connection logs and encryption-lab tamper rejection. Include console output and actual test summary. The initial executed local suite has 11 passing tests; see `docs/VALIDATION.md`. Add genuine screenshots and captions, not illustrative mockups.

## 8. Modifications requested and updates

Maintain a table with actual instructor request, date, change, files and verification. No instructor requests have been supplied yet.

## 9. Learning outcomes

Reflect on framing over a byte stream, concurrent connection lifecycle, application acknowledgment semantics, authenticated encryption, identity trust, password derivation, privacy-aware logging, testing and limits. Each team member should add their own verified learning and contribution.

## 10. CO / PO / PSO mapping

| Outcome area | Evidence to discuss |
| --- | --- |
| CO1 / PO1, PO2, PO3 | Networking concepts, threat analysis, model design and protocol choice |
| CO1 / PO5 | Working Java implementation, tests and tool usage |
| CO4 / PO8, PO10 | Verified task division, actual plan and team reflection |
| CO4 / PO9 | Organized report, diagrams, explanation and demonstration |
| PO11 | Independent learning and informed adoption of cryptographic/networking APIs |

Check exact mapping and numeric strengths against the department's original table; do not infer additional mappings from this guide. Add PSO/SDG mapping only with a defensible project-specific justification and instructor agreement.

## Rubric evidence checklist

- Knowledge/design (10): explain architecture, crypto and trust assumptions.
- Implementation (10): demonstrate Java sockets, modular code and error handling.
- Presentation/report (5+5): verified outputs, clear diagrams, organized explanations and viva preparation.
- Teamwork/task management (5+5): genuine allocation, coordination evidence and reflection.
- Lifelong learning (5+5): explain research/adoption and limitations in your own words.

The supplied rubric mentions C/Java and has wording that can imply multiple language implementations. The project request specifies Java; confirm course expectations with the instructor instead of claiming a C implementation exists.
