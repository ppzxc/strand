---
name: verify-strand
description: "Drive Strand's public Java API over real loopback TCP, TLS, and WebSocket connections to prove connection, authentication, multiplexed request/response, cancellation, deadline, close, and resource-limit behavior. Use when changing Strand behavior, reviewing a Strand change, or when asked to prove a change works with captured runtime evidence."
---

# Verify Strand

Strand is a Java library, not a UI or a long-running service. The user is a Java developer who creates an `NioStrandServer`/`NioStrandClient` or `NettyStrandServer`/`NettyStrandClient`, exchanges `Request` values over a real transport, and observes `RequestResult`, `CloseNotice`, `ShutdownResult`, and `ResourceUsage`.

Verify that public path. Do not use `Endpoint`, `core.internal`, EmbeddedChannel, or test-only setters as the primary proof. Raw-socket and `WirePeer` checks are useful supporting evidence for wire ordering, but they never replace a public API journey.

All commands below run from the repository root. The helper resolves the root from its own location, so it also works when invoked by absolute path.

## Launch

Use a fresh run id for each launch, then reuse it for the doctor, drive, and cleanup sequence:

```bash
export STRAND_VERIFY_RUN_ID="verify-$(date -u +%Y%m%dT%H%M%SZ)-$$"
.agents/skills/verify-strand/scripts/strand-verify launch
```

`launch` refuses a run id that already has evidence, so a new launch cannot erase an earlier proof. To add another feature to an existing run, reuse its run id with `run <feature>` instead of launching again.

Launch compiles the existing public example and integration harnesses with:

```bash
./gradlew :strand-support-examples:testClasses :strand-test-integration:testClasses --console=plain
```

There is no server to keep alive. The usable state is compiled harness classes, a JDK 25+ runtime, and writable evidence directories. A drive starts fresh test JVMs; listeners bind loopback port `0`, so no fixed port or shared application instance is involved.

Launch starts `environment.txt` with a `stage=launch` record and writes `launch.stdout.log`, `launch.stderr.log`, and `launch.exit-code.txt` under `build/strand-verification/$STRAND_VERIFY_RUN_ID/`. Doctor and each drive append their own stage records to the same environment file, so earlier stages are not overwritten.

## Doctor

Run doctor after launch, whenever a drive fails, and before adding a feature to an existing run id:

```bash
.agents/skills/verify-strand/scripts/strand-verify doctor
```

Doctor is read-only with respect to the application. It checks the repository files, executable Gradle wrapper, JDK 25+, compiled test outputs, evidence directory, and drive lock. It does not start a listener or mutate a connection. Its report is `doctor.txt` in the run's evidence directory.

If a build output is missing, run `launch` again. If the drive lock names a live process, wait for that run; never kill it by process name. A stale lock is never reclaimed automatically, because two processes could race while removing it. Confirm the recorded PID is gone, then remove the lock with `STRAND_VERIFY_RUN_ID=<run-id> strand-verify cleanup` when that run has evidence, or remove the lock directory manually.

## Drive

Read [features/README.md](features/README.md), then the feature file being verified. Run exactly one mapped feature:

```bash
.agents/skills/verify-strand/scripts/strand-verify run connect-and-authenticate
.agents/skills/verify-strand/scripts/strand-verify run multiplexed-request-response
.agents/skills/verify-strand/scripts/strand-verify run cancel-and-deadline
.agents/skills/verify-strand/scripts/strand-verify run close-and-release
.agents/skills/verify-strand/scripts/strand-verify run resource-limits
```

`run all` executes the complete example and integration modules. A successful `all` run does not excuse reporting a feature whose own entry point or transport was not exercised.

The helper serializes drives because Gradle's module-level `build/test-results/test` directories are shared. It refuses a second live drive instead of corrupting another run's evidence. Before each drive it removes the selected modules' old test results and runs Gradle with `--no-build-cache -Dorg.gradle.caching=false`, so the copied XML comes from this drive's executed tests rather than a stale or cached run. The system property also overrides this repository's `org.gradle.caching=true`. The application paths inside the tests remain isolated by fresh JVMs and ephemeral loopback ports.

Feature definitions live in `harness/<feature>.tests` and `harness/<feature>.contract`; `scripts/strand-verify` reads them. The primary public API proofs come from `strand-support-examples` and `io.github.ppzxc.strand.test.integration.app`. The raw transport tests supplement those proofs where wire ordering matters.

## Evidence

Evidence stays under:

```text
build/strand-verification/<run-id>/
├── environment.txt
├── launch.stdout.log
├── launch.stderr.log
├── launch.exit-code.txt
├── doctor.txt
├── cleanup.txt
└── <feature>/
    ├── manifest.txt
    ├── proof-contract.txt
    ├── stdout.log
    ├── stderr.log
    ├── exit-code.txt
    └── junit/
        ├── strand-support-examples/
        └── strand-test-integration/
```

`manifest.txt` records the feature, run id, Git SHA, exact Gradle command, start time, finish time, and exit code. `proof-contract.txt` is copied from the feature's `harness/<feature>.contract` file. `junit/` contains the test-case XML copied after the drive. Only modules selected by the feature have a JUnit directory. A zero `exit-code.txt` plus passing JUnit XML is the proof of the assertions named in `proof-contract.txt`.

Proof standards:

- Exercise the public Java API and a real loopback transport, not internal state setters.
- Capture the action and the resulting state: request result status/certainty/payload, authenticated principal, close kind/sender, shutdown kind, and resource observations.
- Verify side effects with `resourcesTerminated()` and zero `ResourceUsage.current()` where the feature owns resources.
- Test TLS certificates are verification scaffolding. Loopback sockets, request/response, framing, authentication, and lifecycle behavior are real; do not replace them with mocks.
- Treat NIO WebSocket as unsupported, not skipped-and-passing. Verify WebSocket only through `strand-netty`.
- A test filter that runs no tests, a skipped transport, or a failed assertion is not proof.

## Cleanup

Run cleanup after every drive, including failed iterations:

```bash
.agents/skills/verify-strand/scripts/strand-verify cleanup
```

Cleanup removes only the run's scratch directory and a stale lock recorded for the same run id, writes `cleanup.txt`, and preserves the evidence directory. It never kills by process name and never removes evidence. A failed drive releases its lock and scratch state through the helper's exit trap; `cleanup` remains safe to run afterward.

After cleanup, confirm the proof still exists:

```bash
test -f "build/strand-verification/$STRAND_VERIFY_RUN_ID/multiplexed-request-response/exit-code.txt" \
  && cat "build/strand-verification/$STRAND_VERIFY_RUN_ID/multiplexed-request-response/exit-code.txt"
```

## Helpers

The executable helper and its fast contract tests are:

```bash
.agents/skills/verify-strand/scripts/strand-verify --help
.agents/skills/verify-strand/scripts/strand-verify self-test
```

The self-test checks feature definitions, the public CLI contract, rejection of unknown features, run-id path safety, stale and live lock handling, evidence-preserving launch, and cleanup. It does not replace a live feature drive.

For a completely fresh proof, use a new run id:

```bash
export STRAND_VERIFY_RUN_ID="verify-$(date -u +%Y%m%dT%H%M%SZ)-$$"
.agents/skills/verify-strand/scripts/strand-verify launch
.agents/skills/verify-strand/scripts/strand-verify doctor
.agents/skills/verify-strand/scripts/strand-verify run multiplexed-request-response
.agents/skills/verify-strand/scripts/strand-verify cleanup
```

## Maintenance

Use `/maintain-verification-skill` after public API or transport changes to compare every feature file with source and exercise the map live. That is a pstack user-level skill in this OpenCode setup; it is not vendored in this repository. If it is unavailable, perform the same source review and live pass manually. Keep product regressions out of the verification skill: report the behavior and preserve the failing evidence rather than weakening a journey.