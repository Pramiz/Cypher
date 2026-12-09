# Complete maintained project tree

Maven packages, resource routes and Windows entry points are unchanged. This tree lists intended public source and documentation files.

```text
Cypher/
|-- .env.example
|-- .github/
|   `-- workflows/
|       `-- ci.yml
|-- .gitignore
|-- README.md
|-- SECURITY.md
|-- docs/
|   |-- AAT-REPORT-GUIDE.md
|   |-- ARCHITECTURE.md
|   |-- PROJECT-AUDIT.md
|   |-- PROJECT-STRUCTURE.md
|   |-- PROTOCOL.md
|   |-- README.md
|   |-- THIRD-PARTY-NOTICES.md
|   `-- VALIDATION.md
|-- frontend/
|   `-- app.js
|-- package-lock.json
|-- package.json
|-- pom.xml
|-- scripts/
|   |-- build.ps1
|   |-- lib/
|   |   `-- Environment.ps1
|   `-- run.ps1
`-- src/
    |-- main/
    |   |-- java/
    |   |   `-- io/
    |   |       `-- cypher/
    |   |           |-- Crypto.java
    |   |           |-- Dashboard.java
    |   |           |-- Main.java
    |   |           |-- Store.java
    |   |           |-- TcpClient.java
    |   |           |-- TcpServer.java
    |   |           `-- Wire.java
    |   `-- resources/
    |       `-- web/
    |           |-- app.js
    |           |-- assets/
    |           |   |-- cypher-logo.svg
    |           |   |-- cypher-mono.svg
    |           |   `-- cypher-symbol.svg
    |           |-- favicon.svg
    |           |-- index.html
    |           `-- style.css
    `-- test/
        `-- java/
            `-- io/
                `-- cypher/
                    |-- CryptoTest.java
                    |-- DashboardTest.java
                    |-- FileTransferTest.java
                    |-- PlatformTest.java
                    |-- StartupTest.java
                    `-- TransferSafetyTest.java
```

## Local-only directories

| Directory | Purpose |
| --- | --- |
| `.tools/` | Downloaded Maven and GitHub CLI helpers |
| `data/` | Runtime SQLite data and logs |
| `node_modules/` | npm dependencies |
| `target/` | Maven classes, test reports and packaged JAR |
| `tmp/` | Temporary transfer files and internal report-render intermediates |
| `output/` | Generated user deliverables, including the academic PDF |

These directories are ignored rather than deleted. Root academic PDFs, Word reports and local report-review notes are also preserved and excluded from source publication. `Store.java` owns the unchanged SQLite schema; no separate migration directory exists or is required. `src/main/resources/web/app.js` is intentionally tracked so a Java-only build can serve the frontend without Node.
