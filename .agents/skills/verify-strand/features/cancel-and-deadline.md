# Cancel and deadline

A developer can cancel a request or attach a local request deadline and retain one deterministic result. Cancellation does not claim to undo remote work, a deadline does not become a wire timeout hint, and the first retained result is not replaced by later events.

## Sub-features

- `request-cancel` requests cancellation and reads the retained `RequestResult`.
- `request-cancel-status` proves a winning cancellation has `Status.CANCELLED`.
- `request-deadline` applies `RequestOptions.deadlineAfter(...)` to one request.
- `request-deadline-status` proves expiration has `Status.DEADLINE_EXCEEDED`, with `Certainty.UNKNOWN` for a request that was already being written.
- `request-result-retention` proves later events do not replace a cancellation result, even while the application executor is stalled.
- `request-after-deadline` proves the connection remains usable after a request deadline.
- `request-timeout-hint` sends a timeout with the request and lets the handler read the time that remains.

## How to get to it (user POV)

- Create a request with `connection.request(Request.of(type, payload))` and call `RequestHandle.cancel()`.
- Create a request with `connection.request(request, RequestOptions.deadlineAfter(duration))`.
- Read `RequestHandle.result()` and inspect `RequestResult.status()`, `certainty()`, and `payload()`.
- Use `Result.isDone()` or `resultNow()` for local observation, and `toCompletionStage(executor)` for asynchronous observation.
- Observe a result with `Result.observe(...)`, or convert it on Netty with `NettyResults.toFuture(...)`.
- In a handler, observe `request.ended()` to learn that the peer cancelled.
- Send a timeout hint with `Request.extensions(Extensions.builder().timeoutMillis(ms).build())`, and read `request.remainingTime()` or `request.extensions().timeoutMillis()` in the handler.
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

- The helper reads exact Gradle filters from `harness/cancel-and-deadline.tests` and the proof contract from `harness/cancel-and-deadline.contract`.
- Cancellation retains `CANCELLED`. The retained result is the same instance after another request's response and a connection abort, over NIO and Netty TCP/TLS.
- A deadline on a request the server already holds gives `DEADLINE_EXCEEDED` with `UNKNOWN` certainty, over NIO and Netty plaintext TCP. The public examples check only the status, over all six combinations.
- `remainingTime()` falls while a request waits behind an earlier handler, and is empty without the hint.
- A later request on the same connection still returns `Status.OK`, and resource usage is empty after close. A cancellation request alone is not treated as proof.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/cancel-and-deadline/`, including `proof-contract.txt`, JUnit XML, and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `cancel()` requests cancellation; it does not prove cancellation won. Read the retained result.
- A request deadline is local. `RequestOptions.deadlineAfter(...)` does not set the wire timeout extension.
- `DEADLINE_EXCEEDED` can have `UNKNOWN` certainty because the peer may have processed the request. A deadline or cancellation that wins before any byte is written gives `NOT_PROCESSED`. Do not rewrite `UNKNOWN` as `NOT_PROCESSED` or retry a non-idempotent operation blindly.
- The examples use a short deadline against a deliberately held request. Wait for the retained result rather than adding sleeps or increasing the deadline to make the path disappear.
- A late response to the cancelled or expired request does not replace the retained result, but this drive does not send one. Module tests cover it; do not report it as proven here.
- `remainingTime()` counts from receipt and stays at `Duration.ZERO` after the hint passes. It does not stop the handler.
- Cancelling the future from `NettyResults.toFuture(...)` does not cancel the request.