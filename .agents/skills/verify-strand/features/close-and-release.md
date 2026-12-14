# Close and release

A developer can close a connection, observe why and by whom it ended, shut down both endpoints, and confirm that transport resources are released. CLOSE, error CLOSE, and transport disconnect remain distinguishable, and shutdown completion is separate from the application-owned executor or event loop.

## Sub-features

- `close-local` closes a connection and observes `CloseNotice.Kind.CLOSE` with sender `LOCAL`.
- `close-peer` observes the peer's CLOSE with sender `PEER`.
- `close-error-or-disconnect` preserves error and disconnect causes without relabeling them as CLOSE.
- `shutdown-result` observes `ShutdownResult.Kind.COMPLETED` for client and server.
- `resource-release` waits for `resourcesTerminated()` and verifies configured resource usage returns to zero.

## How to get to it (user POV)

- Call `connection.close()` and observe `connection.closed()` for a `CloseNotice`.
- Read `CloseNotice.kind()`, `sender()`, error code, and local failure cause where present.
- Call `listener.close()`, `client.shutdown()`, and `server.shutdown()` and inspect `shutdownResult()`.
- Wait for `client.resourcesTerminated()` and `server.resourcesTerminated()`.
- Read `ResourceUsage.current()` for the owner and connection scopes after termination.

## Driving it with strand-verify

Preconditions:

- The baseline launch and doctor from [features/README.md](README.md) passed.
- `STRAND_VERIFY_RUN_ID` is exported in the current shell.
- The test owns both endpoints and their executors; no external process will be killed.

Run:

```bash
.agents/skills/verify-strand/scripts/strand-verify run close-and-release
```

Observable proof:

- `AppExamplesTest` proves local close kind `CLOSE`, server and client shutdown kind `COMPLETED`, and released state over NIO TCP/TLS, Netty TCP/TLS, and Netty WebSocket/WSS.
- `PublicConnectionLifecycleTest` proves on NIO/Netty TCP that the client notice has sender `LOCAL`, the server notice has sender `PEER`, and all owner resource usages are zero after shutdown.
- `CloseIntegrationTest` proves a CLOSE exchange notifies each side exactly once, with kind `CLOSE` and sender `LOCAL` or `PEER`, on real transports.
- `CloseRaceIntegrationTest` proves simultaneous and crossed CLOSE paths send one CLOSE per side, and a CLOSE with a pending response waits for that response.
- `TransportFailureIntegrationTest` proves disconnect/failure paths are reported separately from a CLOSE exchange.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/close-and-release/`, including JUnit XML and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `connection.close()` and `connection.abort()` are different paths. Do not use abort to prove a CLOSE exchange.
- `closed()` completes after the transport has preserved the result and released its own state. Do not assert cleanup before that completion.
- The library does not own the application's executor or Netty event loop group. The examples shut those down in their own `finally` blocks.
- A CLOSE frame sent does not prove the peer application observed it. Check both endpoints' notices where the feature claims peer observation.
- A listener, connection, or resource left behind is a failure even if the response assertions passed.