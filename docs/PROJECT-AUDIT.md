# CYPHER project audit and finalization plan

Audit date: 9 December 2026. Baseline: `5aab3d6` on `main`, tracking `origin/main` at `https://github.com/Pramiz/Cypher.git`. A fetch confirmed no divergent remote commits before editing.

## Current architecture and entry points

The project is a Maven Java 21 application with a locally bundled HTML/CSS/JavaScript dashboard. `io.cypher.Main` launches a loopback TCP service (9090) and HTTP dashboard (8080). `Main client <port>` starts the interactive console client. `scripts/build.ps1` and `scripts/run.ps1` are the Windows entry points; npm builds the frontend bundle with esbuild. No React/Vite server or independent backend framework is present.

`Dashboard` owns a `TcpClient` per browser session. Messaging and file operations traverse real Java TCP sockets to `TcpServer`. `Crypto` implements JCA/JCE primitives; `Wire` implements bounded framing; `Store` initializes SQLite tables and persists account verifiers and event metadata. Existing APIs, environment variables, database schema and Java package names must remain stable.

## Directory inventory before changes

```text
Cypher/
  .github/workflows/ci.yml
  .tools/                         ignored local Maven and GitHub CLI tools
  data/                           ignored SQLite runtime data and logs
  docs/                           protocol, validation, AAT guide, dependency notices
  frontend/app.js                 editable frontend source
  node_modules/                   ignored npm installation
  output/pdf/CYPHER_AAT1_Report.pdf local academic deliverable, initially untracked
  scripts/{build,run}.ps1
  src/main/java/io/cypher/         seven Java classes
  src/main/resources/web/         HTML, CSS, bundle, favicon and vector assets
  src/test/java/io/cypher/         four JUnit test classes
  target/                         ignored Maven build output
  tmp/                            ignored render files and transfer staging
  .env.example, .gitignore, README.md, SECURITY.md
  package.json, package-lock.json, pom.xml
```

The recursive inventory found no second application source tree. The checked-in dashboard bundle is intentional: Java-only builds need it without Node installed. Color and monochrome SVG variants serve different purposes. Runtime directories are not redundant source folders and must not be deleted indiscriminately.

## Existing changes to preserve

Seven modified tracked UI files contain the user's crimson theme, stronger cursor glow, rounded panels, compact glass file chooser and code-style sidebar animation. Preserve these changes in the release. The untracked PDF is user work containing student identifiers; preserve its original path but keep `output/` out of public Git history. No license has been selected; do not invent one.

Additional root-level academic PDFs, a Word report and review notes appeared during finalization. These are preserved where the user placed them and excluded from the source release through root-scoped ignore rules; they are not redundant application files to delete.

## Organizational and engineering findings

| Finding | Risk | Planned correction |
| --- | --- | --- |
| Java and packaged assets already use Maven conventions | Moving paths could break resource routes or the executable JAR | Retain `src/main`, `src/test`, packages and resource routes |
| Windows scripts repeat JDK discovery | Future changes can drift | Share setup through `scripts/lib/Environment.ps1`; retain existing commands |
| README still describes cyan styling and 11 initial tests | Public instructions no longer reflect the application | Update actual UI, test coverage, architecture and documentation links |
| Documentation lacks a navigation index and maintained full tree | Readers cannot easily find operational/security material | Add `docs/README.md`, architecture notes and `docs/PROJECT-STRUCTURE.md` |
| Output PDF contains private academic identifiers | Accidental publication of local user work | Ignore generated deliverables and preserve them locally |
| Transfer startup purges every regular file before binding | Unrelated files could be deleted; a failed second startup can touch a running service's staging | Bind first; clean only UUID-named transfer artifacts |
| Some tests use the default transfer directory | Tests can interfere with a running local service | Isolate all test transfer storage under JUnit temporary directories |
| Transfer admission checks are not atomic across workers | Simultaneous initializations can exceed quota | Serialize admission checks and insertion; retain limits and API |
| Numeric transfer fields silently coerce non-integers | Fractions or overflow can be misinterpreted | Require exact signed 64-bit integers; keep normal requests unchanged |
| Transfer acknowledgment lacks an upload-state guard | Early acknowledgment can discard an unfinished transfer | Reject acknowledgments until READY/DELIVERED |
| HTTP startup can fail after TCP workers start | A failed launch can leave background networking alive | Bind both services before starting workers; close acquired resources on startup failure |

## Verification and publication plan

1. Complete this audit before changing source organization.
2. Make targeted fixes and add regression tests for the identified risks.
3. Preserve the schema, API routes, default ports, frontend layout and current workflow.
4. Run frontend syntax/build checks, Maven clean verification, and localhost startup/asset checks. Keep reported browser verification separate from HTTP integration evidence.
5. Scan intended tracked content and history for credential patterns; exclude runtime data, tools, reports and unrelated personal files. Do not publish if unresolved credential exposure is found.
6. Inspect the final staged diff, fetch again, commit an update and push normally to the existing public `main`; never force-push or replace the remote.
7. Verify repository name, description, visibility, remote commit and CI outcome. Leave the local service running after verification.

No source moves or user-file deletions are planned. The final audit results are recorded in `VALIDATION.md` and the complete maintained tree in `PROJECT-STRUCTURE.md`.
