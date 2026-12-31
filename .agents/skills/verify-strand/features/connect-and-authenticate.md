# Connect and authenticate

A developer can create a client and server, prepare the selected transport, negotiate HELLO, pass the AUTH gate, and only then exchange application requests. The same journey covers NIO TCP/TLS and Netty TCP/TLS/WebSocket/WSS.

## Sub-features

- `connect-nio-tcp` establishes a usable `NioStrandConnection` over loopback TCP.
- `connect-nio-tls` establishes the same public connection over TLS.
- `connect-netty-tcp` and `connect-netty-tls` establish Netty TCP connections.
- `connect-netty-websocket` and `connect-netty-wss` establish Netty WebSocket connections.
- `auth-principal` exposes the server-authenticated client principal to the server handler.
- `connect-local-address` binds the client socket to a chosen local address.
- `auth-gate` prevents application bytes from crossing before AUTH completes.
- `auth-handler-readiness` holds a request that arrives before the server's `handlerFactory` finishes, then delivers it.
- `auth-mutual-tls` requires a client certificate and shows it to the verifier.
- `auth-lifetime` announces a credential lifetime to the client and fails preparation when it ends during a slow `handlerFactory`.

## How to get to it (user POV)

- Build `NioStrandServer` and `NioStrandClient` with `NioSecurity`, `executor`, `resourceLimits`, `preparationDeadline`, `shutdownGrace`, and `shutdownDeadline`. The server also needs `authenticate(...)` and either `handler(...)` or `handlerFactory(...)`; client `credentials(...)` are optional. Then call `listen(...)`, `connect(...)`, or `connectAttempt(...)`.
- Build `NettyStrandServer` and `NettyStrandClient` the same way with an added `eventLoopGroup`, and pass `Transport.tcp()` or `Transport.webSocket(path)` to `listen(...)`, `connect(...)`, or `connectAttempt(...)`.
- Add upgrade request headers on the client with `Transport.webSocket(path).header(name, value)`; `listen(...)` rejects a transport that has headers.
- Bind the client with `localAddress(...)`, and stop an attempt with `cancel()` on the value returned by `connectAttempt(...)`.
- Require client certificates with `NioSecurity.mutualTls(...)` or `NettySecurity.mutualTls(...)`.
- In `authenticate(...)`, read the `AuthenticationRequest` (`remoteAddress()`, `peerCertificates()`) and return `AuthenticationResult.accepted(principal)`, `accepted(principal, lifetimeSeconds)`, `rejected()`, or `unavailable()`.
- Read `credentialLifetime()` on the client connection.
- Observe failed preparation with `onConnectionFailure(...)`, and failed accepts with the server's `onAcceptFailure(...)`.
- The connect result completes after transport preparation, HELLO, authentication, and the client's own handler registration.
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
- The server observes authenticated principal `demo-client`; application request bytes wait for the AUTH acknowledgment for both client-initiated and server-initiated requests. The byte order is proven over plaintext TCP only, on NIO and Netty.
- Over NIO and Netty TCP/TLS, a request sent while the server's `handlerFactory` is blocked is held and then answered `OK`, the server sees the chosen client address, and the client reads the announced credential lifetime.
- Over NIO TLS and Netty TLS, only a client with a certificate connects, and the verifier sees that certificate.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/connect-and-authenticate/`, including copied JUnit XML and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `strand-nio` does not support WebSocket. Do not count a skipped NIO WebSocket path as coverage.
- `NioSecurity.externallySecured()` and `NettySecurity.externallySecured()` describe a transport secured by the surrounding environment; they are not a reason to claim TLS coverage. Use the TLS test cases for TLS proof.
- Netty WebSocket requires `netty-codec-http` on the application classpath. A missing codec throws `IllegalStateException` from `listen(...)`, `connect(...)`, or `connectAttempt(...)`, not from `Transport.webSocket(...)`.
- WebSocket path and subprotocol mismatches fail during upgrade. The documented path is `/strand` unless the default-path case is being exercised.
- A successful TCP connect alone is not readiness. Wait for the public connect result, which completes after preparation, HELLO, AUTH, and the client's own handler registration. It does not wait for the server's `handlerFactory`.
- `ClientLocalAddressTest` skips itself where `127.0.0.2` is unavailable. A skipped case is not proof.
- This drive does not reject a credential, does not call `Transport.header(...)` or `onAcceptFailure(...)`, and does not run mutual TLS over WebSocket. Module tests cover those; do not report them as proven here.
