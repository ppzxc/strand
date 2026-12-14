# Cancel and deadline

A developer can cancel a request or attach a local request deadline and retain one deterministic result. Cancellation does not claim to undo remote work, a deadline does not become a wire timeout hint, and the first retained result is not replaced by later events.

## Sub-features

- `request-cancel` requests cancellation and reads the retained `RequestResult`.
- `request-cancel-status` proves a winning cancellation has `Status.CANCELLED`.
- `request-deadline` applies `RequestOptions.deadlineAfter(...)` to one request.
- `request-deadline-status` proves expiration has `Status.DEADLINE_EXCEEDED` and `Certainty.UNKNOWN`.
- `request-result-retention` proves later events do not replace the first result.
- `request-after-deadline` proves the connection remains usable after a request deadline.

## How to get to it (user POV)

- Create a request with `connection.request(Request.of(type, payload))` and call `RequestHandle.cancel()`.
- Create a request with `connection.request(request, RequestOptions.deadlineAfter(duration))`.
- Read `RequestHandle.result()` and inspect `RequestResult.status()`, `certainty()`, and `payload()`.
- Use `Result.isDone()` or `resultNow()` for local observation, and `toCompletionStage(executor)` for asynchronous observation.
- Continue using the same connection for another request after the deadline result.

## Driving it with strand-verify

Preconditions:

- The baseline launch and doctor from [features/README.md](README.md) passed.
- `STRAND_VERIFY_RUN_ID` is exported in the current shell.
- The test handler deliberately holds selected requests so cancellation and deadline paths are exercised before a response.

Run:

```bash
.agents/skills/verify-strand/scripts/strand-verify run cancel-and-deadline
```

Observable proof:

- `AppExamplesTest` proves `cancelledStatus() == CANCELLED` and `deadlineStatus() == DEADLINE_EXCEEDED` over NIO TCP/TLS, Netty TCP/TLS, and Netty WebSocket/WSS.
- `PublicConnectionLifecycleTest.requestDeadlineCloseNoticeAndResourceReleaseWorkOverPublicConnections` proves on NIO/Netty TCP that deadline certainty is `UNKNOWN`, a later request on the same connection returns `Status.OK`, and resource usage is empty after close.
- `SaturationCrossFlowTest.perConnectionSaturationKeepsCancelResultAndCloseProgressingAndReturnsEveryReservation` proves the retained cancellation result is the same instance after later response, disconnect, and close events; a cancellation request alone is not treated as proof.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/cancel-and-deadline/`, including `proof-contract.txt`, JUnit XML, and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `cancel()` requests cancellation; it does not prove cancellation won. Read the retained result.
- A request deadline is local. `RequestOptions.deadlineAfter(...)` does not set the wire timeout extension.
- `DEADLINE_EXCEEDED` can have `UNKNOWN` certainty because the peer may have processed the request. Do not rewrite it as `NOT_PROCESSED` or retry a non-idempotent operation blindly.
- The examples use a short deadline against a deliberately held request. Wait for the retained result rather than adding sleeps or increasing the deadline to make the path disappear.
- A response that arrives after cancellation or deadline does not replace the first retained result.