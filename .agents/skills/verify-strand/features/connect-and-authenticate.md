# Connect and authenticate

A developer can create a client and server, prepare the selected transport, negotiate HELLO, pass the AUTH gate, and only then exchange application requests. The same journey covers NIO TCP/TLS and Netty TCP/TLS/WebSocket/WSS.

## Sub-features

- `connect-nio-tcp` establishes a usable `NioStrandConnection` over loopback TCP.
- `connect-nio-tls` establishes the same public connection over TLS.
- `connect-netty-tcp` and `connect-netty-tls` establish Netty TCP connections.
- `connect-netty-websocket` and `connect-netty-wss` establish Netty WebSocket connections.
- `auth-principal` exposes the server-authenticated client principal to the server handler.
- `auth-gate` prevents application bytes from crossing before connection preparation and AUTH complete.

## How to get to it (user POV)

- Build `NioStrandServer` and `NioStrandClient` with `NioSecurity`, `Credentials`, `authenticate(...)`, and a handler, then call `listen(...)`, `connect(...)`, or `connectAttempt(...)`.
- Build `NettyStrandServer` and `NettyStrandClient` the same way, and pass `Transport.tcp()` or `Transport.webSocket(path)` to `listen(...)`, `connect(...)`, or `connectAttempt(...)`.
- The connection becomes usable only after transport preparation, HELLO, authentication, and handler registration finish.
- Read `authenticatedPeer().principal()` on the server side and use the returned connection for requests.

## Driving it with strand-verify

Preconditions:

- The baseline launch and doctor from [features/README.md](README.md) passed.
- `STRAND_VERIFY_RUN_ID` is exported in the current shell.
- No fixed-port server is running; the tests create loopback listeners on port `0`.

Run:

```bash
.agents/skills/verify-strand/scripts/strand-verify run connect-and-authenticate
```

Observable proof:

- The helper reads exact Gradle filters from `harness/connect-and-authenticate.tests` and the proof contract from `harness/connect-and-authenticate.contract`.
- Public NIO and Netty clients complete listener setup, transport preparation, HELLO, and AUTH before use over NIO TCP/TLS, Netty TCP/TLS, and Netty WebSocket/WSS.
- The server observes authenticated principal `demo-client`; application request bytes wait for the AUTH acknowledgment for both client-initiated and server-initiated requests.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/connect-and-authenticate/`, including copied JUnit XML and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `strand-nio` does not support WebSocket. Do not count a skipped NIO WebSocket path as coverage.
- `NioSecurity.externallySecured()` and `NettySecurity.externallySecured()` describe a transport secured by the surrounding environment; they are not a reason to claim TLS coverage. Use the TLS test cases for TLS proof.
- Netty WebSocket requires `netty-codec-http` on the application classpath. A missing codec fails at the `Transport.webSocket(...)` call.
- WebSocket path and subprotocol mismatches fail during upgrade. The documented path is `/strand` unless the default-path case is being exercised.
- A successful TCP connect alone is not readiness. Wait for the public connect result, which completes only after preparation, HELLO, AUTH, and handler registration.