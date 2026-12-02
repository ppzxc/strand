# Issue 515 architecture gate evidence

- Owner: build and module owners
- Rules: ADR-0003, ADR-0006, ADR-0007; ARC-004–005; STYLE-009; TST-001
- Base: `6af8a16`; integrated tip: `c849768`
- Environment: JDK 25, Gradle wrapper

## Coverage audit

| Boundary | Existing check | Result and change |
|---|---|---|
| `strand-core` → transport modules | `CoreArchitectureTest.coreHasNoTransportDependencies` and its controlled violation sample | Retained. The negative sample asserts that the failure names the offending class. |
| Product package and module cycles | Existing core subpackage slice rule | Retained. Added strict module-root cycle coverage and unfrozen subpackage-cycle checks for API, NIO, and Netty. No baseline entry was added. |
| NIO ↔ Netty internals | No ArchUnit check | Added rules in both directions for references to the other transport's `internal` package, with one negative sample per direction and source/target location assertions. |
| API DTOs | `DtoRecordTest` checks the two Java 8 DTO exceptions and rejects an unregistered non-record DTO; `MatrixDtoTest` checks the Java 25 load DTO | Retained without widening the DTO set. |
| Generated tests | #514 removes the Instancio seed-extension gate and seeded sample; jqwik replayable property tests in `FramePropertiesTest` replace them. The test dependency verifier requires jqwik and rejects Instancio. | Replaced, not retained. The #514 property test passed in its worktree; the root will re-run validation after integration. |
| Policy exception expiry | Root `checkPolicyExceptions` scans production classes; build-logic rule tests cover expired annotations | Retained. |

ArchUnit is on `strand-core`'s test classpath only. The additional API and transport dependencies are `testRuntimeOnly`; `strand-core`'s main `runtimeClasspath` remains dependency-free. The existing core-to-transport frozen rule remains unchanged. No frozen entry was added for package cycles or transport internals.

The CI workflow runs `./gradlew check --console=plain --no-parallel --rerun-tasks --no-build-cache`, which selects the module `check` tasks including `strand-core:test`.

## Verification

| Command | Result |
|---|---|
| `./gradlew check --console=plain -Dorg.gradle.warning.mode=none` | PASS in 8m31s; 156 actionable tasks (115 executed, 10 from cache, 31 up-to-date). This run included the NIO → Netty negative sample. |
| `./gradlew :strand-core:test --tests '*CoreArchitectureTest' --tests '*ArchUnitBaselinePolicyTest' --console=plain -Dorg.gradle.warning.mode=none --quiet` | PASS after adding both directional samples and package-slice rules; 10 tests. |
| `./gradlew :strand-api:test --tests '*DtoRecordTest' --console=plain -Dorg.gradle.warning.mode=none --quiet` | PASS. |
| `./gradlew :strand-core:test --tests '*FramePropertiesTest'` | PASS on the #514 worktree; 11 jqwik property/example cases. |
| `./gradlew checkPolicyExceptions --console=plain -Dorg.gradle.warning.mode=none --quiet` | PASS. |
| `./gradlew :strand-core:verifyPmdReports :strand-core:spotlessCheck --console=plain -Dorg.gradle.warning.mode=none --quiet` | PASS after adding both directional samples. |
| `./gradlew :strand-core:dependencies --configuration runtimeClasspath --console=plain -Dorg.gradle.warning.mode=none` | PASS; no main runtime dependencies. |

No hosted CI run is claimed here; the repository workflow uses the verified Gradle `check` entry point.
