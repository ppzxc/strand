# Multiplexed request/response

A developer can issue overlapping requests on one long-lived connection and receive each response on its own stream. Both endpoints can initiate requests, multiple clients remain isolated, and a response's status, payload, and certainty stay attached to the correct request.

## Sub-features

- `request-echo` sends a typed request payload and receives the matching response payload.
- `request-overlap` keeps concurrent requests and their responses matched by stream id.
- `request-bidirectional` lets the server issue a request on the same connection while client requests are active.
- `request-many-clients` isolates sixteen simultaneous client connections.
- `request-volume` maps 1,000 sequential requests with up to 50 outstanding to their own responses.
- `request-certainty` exposes `Certainty.RESPONSE` for answered requests.

## How to get to it (user POV)

- Call `connection.request(Request.of(type, payload))` and retain the returned `RequestHandle`.
- Observe `RequestHandle.result()` to read `RequestResult.status()`, `payload()`, and `certainty()`.
- In a handler, read `request.type()` and `request.payload()`, then call `request.respond(Status.OK, responsePayload)`.
- Use `request.connection().request(...)` for a server-initiated request on the same connection.
- Run the same public API over NIO TCP/TLS or Netty TCP/TLS/WebSocket/WSS.

## Driving it with strand-verify

Preconditions:

- The baseline launch and doctor from [features/README.md](README.md) passed.
- `STRAND_VERIFY_RUN_ID` is exported in the current shell.
- The drive owns its test JVMs and loopback listeners; no other `strand-verify run` is active.

Run:

```bash
.agents/skills/verify-strand/scripts/strand-verify run multiplexed-request-response
```

Observable proof:

- `AppExamplesTest` proves the public user path over all six transport/security combinations: `echo:hello` returns with `Status.OK`, and the server-initiated reverse request returns `ack` with `Status.OK`.
- `RequestResponseIntegrationTest` proves overlapping requests return statuses `0` and `1` on their own stream ids.
- `BidirectionalIntegrationTest` proves three requests per side keep client odd stream ids and server even stream ids separate.
- `MultiClientIntegrationTest` proves sixteen simultaneous clients receive only their own responses.
- `RequestVolumeIntegrationTest` proves 1,000 request/response pairs retain their mapping with up to 50 outstanding requests.
- `SaturationCrossFlowTest.perConnectionSaturationKeepsCancelResultAndCloseProgressingAndReturnsEveryReservation` proves overlapping public requests remain matched while a third request is refused.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/multiplexed-request-response/`, with JUnit XML for both modules and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- `RequestVolumeIntegrationTest`, `MultiClientIntegrationTest`, `RequestResponseIntegrationTest`, and `BidirectionalIntegrationTest` use `WirePeer` to inspect wire ordering. They are supporting wire evidence, not the public API journey. `AppExamplesTest` and `SaturationCrossFlowTest` supply the public path.
- Do not weaken the proof to one sequential request. Strand's distinguishing behavior is response matching while requests overlap and while both endpoints initiate requests.
- `RequestResult.payload()` is a copy. Assert the payload from the result, not the mutable request buffer.
- `ResponseAcceptance.ACCEPTED` only means the local endpoint admitted a response. It does not prove the peer received it; read the requester's `RequestResult` for end-to-end proof.
- The raw tests run across their parameterized transport matrix. Do not report a single transport as the whole matrix.