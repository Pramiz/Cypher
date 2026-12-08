# CYPHER protocol

All sockets bind to localhost. The protocol is a bounded educational application protocol over TCP, not a replacement for TLS.

1. Server sends its RSA-3072 public key as an X.509 DER length-prefixed frame.
2. Bridge compares it with the in-process server key. CLI assumes a trusted localhost server.
3. Client creates a 32-byte AES key and sends an RSA-OAEP encrypted key. OAEP digest and MGF1 digest both use SHA-256; label is empty.
4. Both sides exchange AES-GCM frames with a random 12-byte nonce prefix and a 16-byte tag suffix. `seq` counters begin at one independently in each direction, inside encrypted JSON.
5. Client sends REGISTER or LOGIN with name/password. REGISTER creates an account but does not sign in. LOGIN establishes the named peer. Every request receives exactly one encrypted response.
6. Authenticated commands are SEND (`to`, `text`), POLL, STATUS. Unknown commands receive structured errors. SEND returns a UUID and UTC timestamp when the recipient's memory inbox accepts the message. POLL drains that inbox.
7. Invalid frame length, invalid GCM tag, replay/out-of-order sequence, malformed JSON, transport failure or timeout terminates the connection. Validly framed requests with invalid application fields receive safe errors.

Example decrypted request (shown for documentation; transmitted encrypted):

```json
{"op":"SEND","to":"bob","text":"Hello","seq":2}
```

All fields named here are case-sensitive. Responses include `ok`, optional `message`, and `seq`. POLL adds `messages`; STATUS adds `stats`. A message has `id`, `from`, `to`, `text`, `at`. Network framing uses DataInputStream.readFully rather than assuming a single read receives a complete packet.

At most 64 socket workers run concurrently; extra sockets are closed. Each user has one active session and an inbox of 100 messages, each limited to 4096 Java string code units. The handshake deadline is 15 seconds; authenticated idle timeout is 120 seconds. Browser cookies expire after one hour. There is no automatic CLI keepalive or durable retry mechanism.

The dashboard accepts same-origin JSON POSTs at `/api/register`, `/api/login`, `/api/logout`, `/api/state`, `/api/send`, `/api/lab`. All except registration/login require a session cookie. `/api/state` polls a real TCP client and returns live counters, usernames and the latest 100 SQLite event rows. `/api/lab` executes JCA AES-GCM with an ephemeral key and modified-tag check, never returning the key.
