# Resource limits

A developer can configure per-connection and per-owner resource limits, observe local refusal when a limit is exhausted, and still make progress on cancellation, results, and connection close. Resource usage exposes current, high-water, limit, and rejection observations without weakening the configured budget.

## Sub-features

- `limit-connection` enforces the per-connection outgoing request limit.
- `limit-owner` enforces the owner-wide limit across multiple connections.
- `limit-refusal` returns `Status.RESOURCE_EXHAUSTED` with `Certainty.NOT_PROCESSED` and the exhausted `Resource` when the sender's own limit is full.
- `limit-peer-refusal` returns `Certainty.NOT_PROCESSED` when the receiver's limit is full.
- `limit-admission` refuses a connection attempt over the preparing-connection limit.
- `limit-observation` exposes current, high-water, limit, and rejection values.
- `limit-progress` keeps cancellation, retained results, and close progressing while saturated.
- `limit-release` returns all resource reservations to zero after connections end and running handlers, authenticators, and factories return.

## How to get to it (user POV)

- Configure `ResourceLimits` through the server and client builders using `ConnectionLimits` and `OwnerLimits`. `ResourceLimits.forConnections(perConnection, connections)` derives the owner limits, and `progressBytes(NioMinimumProgress.of(...))` or `progressBytes(NettyMinimumProgress.of(...))` sets the progress space.
- Submit requests until the configured outgoing request or byte budget is exhausted.
- Inspect `RequestResult.status()`, `certainty()`, and `resource()` for a locally refused request.
- Inspect `ResponseAcceptance.kind()` for `AcceptanceKind.RESOURCE_EXHAUSTED` when a response is refused, and `ResourceExhaustedException` when an observer is refused.
- Inspect `connection.resourceUsage(resource)` and client/server `resourceUsage(resource)` for `current()`, `highWater()`, `limit()`, and `rejections()`.
- Cancel a request, close connections, call `client.shutdown()` and `server.shutdown()`, await `resourcesTerminated()`, and re-read usage.

## Driving it with strand-verify

Preconditions:

- The baseline launch and doctor from [features/README.md](README.md) passed.
- `STRAND_VERIFY_RUN_ID` is exported in the current shell.
- The tests intentionally configure small limits. Do not substitute production-sized limits or remove the overflowing request.

Run:

```bash
.agents/skills/verify-strand/scripts/strand-verify run resource-limits
```

Observable proof:

- The helper reads exact Gradle filters from `harness/resource-limits.tests` and the proof contract from `harness/resource-limits.contract`.
- Per-connection and owner-wide saturation refuses the excess outgoing request with `RESOURCE_EXHAUSTED`, `NOT_PROCESSED`, and `Resource.OUTGOING_REQUESTS`; rejection and high-water observations advance, and a later request is accepted after a cancellation frees a slot.
- While four connections race an owner limit of 10, exactly 10 requests are held in either direction and every other request ends `NOT_PROCESSED`. Usage polled during the race keeps current ≤ high-water ≤ limit.
- Cancellation still returns `CANCELLED`, a valid response remains `RESPONSE`, disconnect completes pending results with the expected certainty, and client and server usage returns to zero, including `TOTAL_CONNECTIONS`.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/resource-limits/`, including JUnit XML and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `AppRig` and `AppTypes` are test harnesses over the public API, not a separate product API. Do not replace their assertions with direct `core` or `internal` calls.
- The tests run NIO and Netty over TCP and TLS. A single green transport is not the whole matrix, and limits over WebSocket are not proven here.
- Do not raise the small configured limits to avoid refusal. The refusal and subsequent progress are the behavior under test.
- A full local limit gives `RESOURCE_EXHAUSTED` and names the resource. A receiver's refusal gives `UNAVAILABLE` with an empty `resource()`; this drive checks its certainty only, and module tests check the status.
- A request larger than the peer's frame size is `RESOURCE_EXHAUSTED` with `Resource.PEER_FRAME_SIZE`. Raising the local limits does not help.
- An owner-limit refusal raises the client's or server's `rejections()`, not the connection's. Read the scope that refused.
- Nothing queues for local capacity. A refused request must be sent again.
- High-water and rejection observations are part of the proof. A final zero current value without the saturation observations does not prove the limit was reached.