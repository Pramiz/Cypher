# CYPHER documentation

Start with the [project README](../README.md) for installation, execution and the two-account demonstration.

| Document | Purpose |
| --- | --- |
| [Architecture](ARCHITECTURE.md) | Components, storage boundaries, route contracts and resource limits |
| [Protocol](PROTOCOL.md) | TCP framing, commands and encrypted file-transfer lifecycle |
| [Security](../SECURITY.md) | Implemented controls, trust assumptions and known limitations |
| [Validation](VALIDATION.md) | Executed checks and distinctions between historical/current evidence |
| [Project audit](PROJECT-AUDIT.md) | Pre-change inventory, preservation requirements, findings and finalization plan |
| [Complete project tree](PROJECT-STRUCTURE.md) | Maintained source tree and excluded local directories |
| [AAT report guide](AAT-REPORT-GUIDE.md) | Academic report outline and evidence checklist |
| [Third-party notices](THIRD-PARTY-NOTICES.md) | Licenses for bundled dashboard dependencies |

Generated academic PDFs and their source/render intermediates stay local in ignored `output/` and `tmp/`. They may contain student identifiers and are not public repository artifacts. No local user report or runtime database is removed by repository finalization.

Root-level academic PDFs, Word deliverables and the local report-review notes are also excluded from publication and remain in place.

## Maintenance conventions

- Java networking/cryptography stays in `src/main/java/io/cypher`; tests stay in `src/test/java/io/cypher`.
- Edit dashboard JavaScript in `frontend/app.js`, then run `npm run build` and commit the refreshed `src/main/resources/web/app.js`. The bundle intentionally supports Java-only installs.
- Edit CSS, HTML and vector assets directly in `src/main/resources/web`; Java serves an explicit resource allowlist.
- `Store.java` remains the authoritative schema initializer. There are no external migrations to move or execute.
- Keep passwords, tokens, private keys, SQLite data, logs, temporary file payloads and private reports out of commits.
