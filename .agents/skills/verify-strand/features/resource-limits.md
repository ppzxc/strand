# Resource limits

A developer can configure per-connection and per-owner resource limits, observe local refusal when a limit is exhausted, and still make progress on cancellation, results, and connection close. Resource usage exposes current, high-water, limit, and rejection observations without weakening the configured budget.

## Sub-features

- `limit-connection` enforces the per-connection outgoing request limit.
- `limit-owner` enforces the owner-wide limit across multiple connections.
- `limit-refusal` returns `Status.RESOURCE_EXHAUSTED` with `Certainty.NOT_PROCESSED` and the exhausted `Resource`.
- `limit-observation` exposes current, high-water, limit, and rejection values.
- `limit-progress` keeps cancellation, retained results, and close progressing while saturated.
- `limit-release` returns all resource reservations to zero after connections end.

## How to get to it (user POV)

- Configure `ResourceLimits` through the server and client builders using `ConnectionLimits` and `OwnerLimits`.
- Submit requests until the configured outgoing request or byte budget is exhausted.
- Inspect `RequestResult.status()`, `certainty()`, and `resource()` for a locally refused request.
- Inspect `connection.usage(resource)` and client/server `usage(resource)` for `current()`, `highWater()`, `limit()`, and `rejections()`.
- Cancel a request, close connections, await `resourcesTerminated()`, and re-read usage.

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

- `SaturationCrossFlowTest` proves per-connection and owner-wide saturation: the excess request has `RESOURCE_EXHAUSTED`, `NOT_PROCESSED`, and `Resource.OUTGOING_REQUESTS`; rejection and high-water observations advance; a later request remains pending until capacity exists.
- The same test proves cancellation still returns `CANCELLED`, a valid response remains `RESPONSE`, disconnect completes pending results with the expected certainty, and current usage returns to zero.
- `ResourceReleaseTest` proves listener, connection, and owner resource release on close and abort paths.
- `ReservedStatusTest` proves reserved status/resource behavior remains distinguishable from application responses.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/resource-limits/`, including JUnit XML and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `AppRig` and `AppTypes` are test adapters over the public API, not a separate product API. Do not replace their assertions with direct `core` or `internal` calls.
- `SaturationCrossFlowTest` runs all `RigKind` transports, including TLS variants. A single green transport is not the whole matrix.
- Do not raise the small configured limits to avoid refusal. The refusal and subsequent progress are the behavior under test.
- `RESOURCE_EXHAUSTED` can be a local refusal with `NOT_PROCESSED`; it can also appear in other contexts. Read certainty and resource rather than relying on status alone.
- High-water and rejection observations are part of the proof. A final zero current value without the saturation observations does not prove the limit was reached.