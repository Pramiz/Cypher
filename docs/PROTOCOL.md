# CYPHER protocol

All sockets bind to localhost. The protocol is a bounded educational application protocol over TCP, not a replacement for TLS.

1. Server sends its RSA-3072 public key as an X.509 DER length-prefixed frame.
2. Bridge compares it with the in-process server key. CLI assumes a trusted localhost server.
3. Client creates a 32-byte AES key and sends an RSA-OAEP encrypted key. OAEP digest and MGF1 digest both use SHA-256; label is empty.
4. Both sides exchange AES-GCM frames with a random 12-byte nonce prefix and a 16-byte tag suffix. `seq` counters begin at one independently in each direction, inside encrypted JSON.
5. Client sends REGISTER or LOGIN with name/password. REGISTER creates an account but does not sign in. LOGIN establishes the named peer. Every request receives exactly one encrypted response.
6. Authenticated commands are `SEND` (`to`, `text`), `POLL`, `STATUS`, `FILE_INIT`, `FILE_CHUNK`, `FILE_COMPLETE`, `FILE_CANCEL`, `FILE_GET_CHUNK`, `FILE_ACK`. Unknown commands receive structured errors. `SEND` returns a UUID and UTC timestamp when the recipient's memory inbox accepts the message. `POLL` drains `messages`, incoming `files` notifications, and `fileUpdates` status transitions.
7. File transfers support payloads from `0` bytes up to `10 MiB` (`10,485,760` bytes), split into `32 KiB` (`32,768` byte) chunks so each Base64-encoded chunk fits well within the `65,536`-byte `Wire.MAX` frame limit alongside AES-256-GCM overhead and allows `POLL` and `SEND` commands to interleave between chunks.
   - `FILE_INIT` (`to`, `filename`, `size`, `sha256`): validates recipient connection, filename safety, size limit, SHA-256 hex format, and server/user concurrency and storage bounds; returns a UUID transfer `id` and `chunkSize`.
   - `FILE_CHUNK` (`id`, `index`, `data`): validates sender ownership, strict sequential chunk `index`, decoded byte length (`1..32,768`), and cumulative size; writes to `<transferDir>/<id>.part` and updates the server-side SHA-256 digest.
   - `FILE_COMPLETE` (`id`): verifies `receivedBytes == size` and exact SHA-256 digest match, moves `<id>.part` to `<id>.bin`, queues a file offer in the recipient's `fileInbox`, and returns `SERVER_ACCEPTED`.
   - `FILE_GET_CHUNK` (`id`, `offset`, `length`): recipient-only; reads up to `32,768` bytes from `<id>.bin`.
   - `FILE_ACK` (`id`, `status`): recipient-only; `RECEIVED` or `DOWNLOADED`. `DOWNLOADED` deletes `<id>.bin`, increments the completed files counter, and notifies the sender.
   - `FILE_CANCEL` (`id`): sender or recipient; deletes temporary `.part`/`.bin` storage and notifies the peer.
8. Invalid frame length, invalid GCM tag, replay/out-of-order sequence, malformed JSON, transport failure or timeout terminates the connection. Validly framed requests with invalid application fields or unauthorized transfer IDs receive safe errors.

Example decrypted request (shown for documentation; transmitted encrypted):

```json
{"op":"SEND","to":"bob","text":"Hello","seq":2}
```

All fields named here are case-sensitive. Responses include `ok`, optional `message`, and `seq`. `POLL` adds `messages`, `files`, and `fileUpdates`; `STATUS` adds `stats`. A message has `id`, `from`, `to`, `text`, `at`. Network framing uses `DataInputStream.readFully` rather than assuming a single read receives a complete packet.

At most 64 socket workers run concurrently; extra sockets are closed. Each user has one active session, a text inbox of 100 messages (each limited to 4096 Java string code units), and a file inbox of 50 offers. Server-wide file transfer bounds: at most 16 active/pending transfers, 2 concurrent uploads per user, `128 MiB` total temporary storage, 120-second upload inactivity timeout, and 600-second (10-minute) ready-file expiration. The handshake deadline is 15 seconds; authenticated idle timeout is 120 seconds. Browser cookies expire after one hour. There is no automatic CLI keepalive or durable retry mechanism.

The dashboard accepts same-origin JSON POSTs at `/api/register`, `/api/login`, `/api/logout`, `/api/state`, `/api/send`, `/api/lab`, `/api/file/init`, `/api/file/complete`, and `/api/file/cancel`, raw `application/octet-stream` chunk POSTs at `/api/file/chunk?id=...&index=...`, and authenticated `GET` downloads at `/api/file/download?id=...`. All except registration/login require a session cookie. `/api/state` polls a real TCP client and returns live counters, usernames, messages, incoming file offers, file status updates, and the latest 100 SQLite event rows. `/api/file/init`, `/api/file/chunk`, `/api/file/complete`, `/api/file/cancel`, and `/api/file/download` all traverse the bridge session's real `TcpClient` socket to `TcpServer`. `/api/lab` executes JCA AES-GCM with an ephemeral key and modified-tag check, never returning the key.
