# Close and release

A developer can close a connection, observe why and by whom it ended, shut down both endpoints within a deadline, and confirm that transport resources are released. CLOSE, error CLOSE, and transport disconnect remain distinguishable, and shutdown completion is separate from the application-owned executor or event loop.

## Sub-features

- `close-local` closes a connection and observes `CloseNotice.Kind.CLOSE` with sender `LOCAL`.
- `close-peer` observes the peer's CLOSE with sender `PEER`.
- `close-credential` ends a connection from the server because a credential expired or was revoked, or because of excessive use.
- `close-lifetime` closes a connection by itself when the announced credential lifetime ends.
- `close-unresponsive` ends an idle connection whose peer stopped reading, and reports the last ping round trip.
- `close-error-or-disconnect` preserves error and disconnect causes without relabeling them as CLOSE.
- `shutdown-result` observes `ShutdownKind.COMPLETED` for client and server.
- `shutdown-deadline` observes `ShutdownKind.DEADLINE_EXCEEDED` with the remaining resources, and later termination that does not change the result.
- `resource-release` waits for `resourcesTerminated()` and verifies configured resource usage returns to zero.

## How to get to it (user POV)

- Call `connection.close()` and observe `connection.closed()` for a `CloseNotice`.
- Read `CloseNotice.kind()`, `sender()`, `errorCode()`, `cause()`, and `reason()` where present. Only a peer's CLOSE can have a reason.
- Call `connection.abort()` to disconnect without a CLOSE exchange.
- On the server, call `connection.expireCredential()` or `revokeCredential()`. On either side, call `closeExcessiveUse()`.
- Read `connection.lastPingRoundTrip()`; it is empty until an idle ping is answered.
- Configure `shutdownGrace(...)`, `shutdownDeadline(...)`, and `closeFinishDeadline(...)` on the builders. The deadline must be longer than the grace.
- Call `listener.close()`, `client.shutdown()`, and `server.shutdown()` and inspect `shutdownResult()`: `kind()` and `remainingResources()`. After a missed deadline, the `shutdown()` future fails with `ShutdownDeadlineExceededException`.
- Wait for `client.resourcesTerminated()` and `server.resourcesTerminated()` after calling `shutdown()`; without it they never complete.
- Claim handlers that a late `handlerFactory` produced with `server.unreleasedHandlers()`.
- Read `resourceUsage(resource).current()` on the client and server after termination.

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

- The helper reads exact Gradle filters from `harness/close-and-release.tests` and the proof contract from `harness/close-and-release.contract`.
- Public examples prove local close kind `CLOSE`, server and client shutdown kind `COMPLETED`, and released state over NIO TCP/TLS, Netty TCP/TLS, and Netty WebSocket/WSS.
- Over plaintext TCP on NIO and Netty, the client notice has sender `LOCAL`, the server notice has sender `PEER`, and owner resource usages are zero after shutdown.
- Simultaneous CLOSE gives one notice per side on NIO and Netty. On NIO only, crossed CLOSE sends one CLOSE frame per side, and a CLOSE with a pending response waits for that response.
- Over NIO and Netty TCP/TLS, credential expiry ends as `CLOSE`; revocation and excessive use end as `ERROR_CLOSE` with their own error codes; and a silent peer ends as `ERROR_CLOSE`.
- Over the same four, shutdown completes when it races the last handler return. A handler held past the deadline gives `DEADLINE_EXCEEDED` with `HANDLER_TASKS` remaining, and its later return completes `resourcesTerminated()`.
- Disconnect and failure paths are reported separately from a CLOSE exchange.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/close-and-release/`, including JUnit XML and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `connection.close()` and `connection.abort()` are different paths. Do not use abort to prove a CLOSE exchange.
- `closed()` completes after the transport has preserved the result and released its own state. Do not assert cleanup before that completion.
- The library does not own the application's executor or Netty event loop group. The examples shut those down in their own `finally` blocks.
- A CLOSE frame sent does not prove the peer application observed it. Check both endpoints' notices where the feature claims peer observation.
- A listener, connection, or resource left behind is a failure even if the response assertions passed. The exception is a test that deliberately holds a handler past the shutdown deadline.
- Handler tasks can outlive their connection. Read zero usage after `resourcesTerminated()`, not after `closed()`.
- `PublicConnectionLifecycleTest.testJvmMatchesRequestedRuntime` is skipped unless the build requests another Java version. That skip is expected.
- No case here sends a CLOSE reason, so `CloseNotice.reason()` is not proven by this drive. Module tests cover it.