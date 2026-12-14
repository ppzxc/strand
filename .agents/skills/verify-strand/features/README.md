# Strand verification map

This directory is the maintained source for verifying Strand's user-facing library behavior. Read this index first, then the feature file that matches the change. The user is a Java developer calling the public API; the network is real loopback TCP, TLS, or WebSocket.

## Baseline preconditions

- Run from the repository root with JDK 25 or newer and the checked-in `./gradlew`.
- Start a fresh run and keep the same `STRAND_VERIFY_RUN_ID` in the shell:

  ```bash
  export STRAND_VERIFY_RUN_ID="verify-$(date -u +%Y%m%dT%H%M%SZ)-$$"
  .agents/skills/verify-strand/scripts/strand-verify launch
  .agents/skills/verify-strand/scripts/strand-verify doctor
  ```

- Require both commands to exit `0`. Launch compiles the harnesses; doctor confirms the JDK, build outputs, evidence directory, and lock state.
- Use a fresh run id for each launch. `launch` refuses a run id that already has evidence; use `run <feature>` to add a feature to an existing run instead.
- Use only listeners created by the current test JVM. They bind loopback port `0`; never attach to a developer's process or use `ServerExample`'s default port `9000`.
- Do not run two `strand-verify run` commands concurrently, and do not run another Gradle test task that writes these modules' results during a drive. The helper holds `build/strand-verification/.drive.lock` because Gradle test result directories are shared.

## Transport matrix

| Transport | Public module | Coverage |
|---|---|---|
| TCP | `strand-nio`, `strand-netty` | Public examples and integration tests |
| TLS | `strand-nio`, `strand-netty` | Public examples with test TLS contexts |
| WebSocket | `strand-netty` only | `Transport.webSocket("/strand")` and default-path WebSocket |
| TLS + WebSocket | `strand-netty` only | TLS context plus `Transport.webSocket()` |

NIO WebSocket is intentionally unsupported. Do not report it as a passing or silently skipped entry point.

## Driving conventions

- Run commands literally from the repository root and preserve the current run id.
- Use the feature file's `strand-verify run <feature>` command, then inspect that feature's evidence directory.
- Start every recipe from the baseline unless the feature lists another precondition.
- Treat public examples and `io.github.ppzxc.strand.test.integration.app` tests as the primary user path.
- Use raw-socket, `WirePeer`, and conformance checks only for wire-level facts that the public API cannot expose.
- Do not use `Endpoint`, `core.internal`, EmbeddedChannel, or internal setters as a substitute journey.
- Use test TLS certificates only as verification scaffolding. Loopback sockets and all protocol behavior are real; do not mock request handling, authentication decisions, framing, or connection lifecycle.

## Proof and skip reporting

- Record the feature ID, transport, Git SHA, JDK, command, exit code, and run id with every proof.
- Capture the user action and resulting state: request result, authenticated principal, close notice, shutdown result, or resource observations.
- A zero exit code without the expected JUnit XML, or a test filter that ran no tests, is not proof.
- Confirm side effects: listeners and connections close, transport resources terminate, and owned resource usage returns to zero.
- Report an unreachable entry point with its attempted command and missing precondition. Never report it as verified through another entry point.
- Keep evidence after cleanup. The helper writes it below `build/strand-verification/<run-id>/` and removes only scratch state and stale locks.

## Feature entry contract

Each feature file starts with an H1 and one paragraph describing user-visible behavior. It has exactly these four H2 sections in order:

1. `Sub-features` lists stable IDs and the behavior each one covers.
2. `How to get to it (user POV)` lists every public API entry point.
3. `Driving it with strand-verify` starts with `Preconditions:` and pairs exact commands with observable results.
4. `Gotchas` lists traps that invalidate a run.

Keep implementation details out of the map except where they identify a public entry point, a real command, required state, or observable proof. Exact Gradle filters and machine-readable proof contracts live in `harness/<feature>.tests` and `harness/<feature>.contract`; keep those files in step with the feature documents.

## Features

- [Connect and authenticate](./connect-and-authenticate.md) covers NIO/Netty connection preparation, TLS, WebSocket, and the AUTH gate.
- [Multiplexed request/response](./multiplexed-request-response.md) covers overlapping requests, bidirectional requests, response matching, and many clients.
- [Cancel and deadline](./cancel-and-deadline.md) covers retained cancellation and request-deadline results.
- [Close and release](./close-and-release.md) covers CLOSE notices, shutdown results, transport release, and resource cleanup.
- [Resource limits](./resource-limits.md) covers local refusal, resource observations, and progress while saturated.