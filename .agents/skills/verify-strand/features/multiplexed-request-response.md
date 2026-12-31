# Multiplexed request/response

A developer can issue overlapping requests on one long-lived connection and receive each response on its own stream. Both endpoints can initiate requests, multiple clients remain isolated, and a response's status, payload, and certainty stay attached to the correct request.

## Sub-features

- `request-echo` sends a typed request payload and receives the matching response payload.
- `request-overlap` keeps concurrent requests and their responses matched by stream id.
- `request-bidirectional` lets the server issue a request on the same connection while client requests are active.
- `request-many-clients` isolates sixteen simultaneous client connections.
- `request-volume` completes 1,000 sequential requests with up to 50 outstanding, each with its expected status.
- `request-certainty` exposes `Certainty.RESPONSE` for answered requests.
- `request-handler-failure` answers a request whose handler threw, reports the failure locally, and keeps the connection serving.
- `request-reserved-status` rejects a reserved response status and keeps the request answerable.

## How to get to it (user POV)

- Call `connection.request(Request.of(type, payload))` and retain the returned `RequestHandle`.
- Observe `RequestHandle.result()` to read `RequestResult.status()`, `payload()`, and `certainty()`.
- In a handler, read `request.type()` and `request.payload()`, then call `request.respond(Status.OK, responsePayload)`.
- Use `request.connection().request(...)` for a server-initiated request on the same connection. The client needs its own `handler(...)`; without one the server receives `Status.UNIMPLEMENTED`.
- Register `onHandlerFailure(...)` on the client or server builder to receive the request and the exception when a handler throws. The peer sees only the status.
- Attach metadata with `Request.extensions(...)` and read it with `IncomingRequest.extensions()`.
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

- The helper reads exact Gradle filters from `harness/multiplexed-request-response.tests` and the proof contract from `harness/multiplexed-request-response.contract`.
- The public path proves `echo:hello` and server-initiated `ack` responses over all six transport/security combinations.
- Overlapping and bidirectional requests keep their own status and certainty, and sixteen simultaneous clients each complete their own requests. On NIO the drive also checks stream ids.
- 1,000 requests with up to 50 outstanding each receive the expected status. The expected status repeats every 8 requests.
- A handler that throws gives the peer only a status, the callback receives the same request and exception, and the connection keeps serving over NIO and Netty TCP/TLS.
- Evidence is in `build/strand-verification/$STRAND_VERIFY_RUN_ID/multiplexed-request-response/`, with JUnit XML for both modules and `exit-code.txt` containing `0`.

Clean up with `.agents/skills/verify-strand/scripts/strand-verify cleanup` after inspecting the evidence.

## Gotchas

- The `WirePeer` tests call the public API through adapters, and on NIO they also inspect frames for stream ids. Their handlers answer every request with the same payload, so they do not prove payload matching between overlapping requests. Only the public examples and the saturation test check a response payload.
- Do not weaken the proof to one sequential request. Strand's distinguishing behavior is response matching while requests overlap and while both endpoints initiate requests.
- `RequestResult.payload()` is a copy. Assert the payload from the result, not the mutable request buffer.
- `AcceptanceKind.ACCEPTED` from `ResponseAcceptance.kind()` only means the local endpoint admitted a response. It does not prove the peer received it; read the requester's `RequestResult` for end-to-end proof.
- The `WirePeer` tests run on NIO and Netty over plaintext TCP; the saturation, handler-failure, and reserved-status tests add TLS. WebSocket runs only in the public examples, so overlap over WebSocket is not proven here.