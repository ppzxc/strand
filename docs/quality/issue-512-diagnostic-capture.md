# Issue #512: initial diagnostic capture

Captured 2026-11-28 (Asia/Seoul) from the first full collection. TSVs preserve each diagnostic location and rule; raw generated XML/log files are not committed.

| Tool | Collection commit | Reports/logs | Findings | Rules/checkers |
|---|---|---:|---:|---:|
| PMD | `436e31bb7a207a3fa76931be78eb6d62a1f19262` | 19 managed + 2 consumers | 34,715 managed + 78 consumer | 110 |
| SpotBugs | `95385f6b43199c587671341fb8127b4de37535d6` | 19 XML | 549 | 37 |
| Error Prone | `c1acb37caaae49b75eacddf9bfedc252f9c5c909` | 19 source-set logs | 3726 | 63 |

Integrated collection head: `c849768c8c9059083d74714f6089ce45f5ae7021`. The root `./gradlew check --console=plain --no-parallel --rerun-tasks --no-build-cache` passed there: diagnostic findings were collected as warnings, and analysis/report generation had no failures or missing managed reports.

## Latest full inventory — 2026-12-02

At integrated head `caeb574`, `./gradlew deployTest --console=plain --no-parallel --rerun-tasks --no-build-cache` passed in 9m29s. It refreshed 19 managed Java source-set reports and verified all four Gradle/Maven consumers. PMD reports contain 1,164 findings across 23 reports. SpotBugs reports contain 547 findings across 23 reports, with no analysis errors. A separate fresh compile capture collected Error Prone logs for all 19 managed source sets. It found one warning, `RemoveUnusedImports` in `strand-api` test. No report was missing or truncated.

| Tool | Findings | Report coverage | State |
|---|---:|---:|---|
| PMD 7.29.0 | 1,164 | 23/23 | Warnings collected; #512 cleanup remains |
| SpotBugs 4.10.5 | 547 | 23/23 | Warnings collected; #512 cleanup remains |
| Error Prone 2.52.0 | 1 | 19/19 Gradle source sets | `RemoveUnusedImports` remains in API tests |

### PMD findings by module and source set

| Module | Source set | Findings |
|---|---|---:|
| build-logic | main / test | 0 / 0 |
| Gradle classpath consumer | main | 0 |
| Gradle modulepath consumer | main | 0 |
| Maven classpath consumer | main | 0 |
| Maven modulepath consumer | main | 0 |
| strand-api | main / test | 1 / 6 |
| strand-benchmark | jmh | 0 |
| strand-conformance | test | 119 |
| strand-core | main / test / testFixtures | 65 / 74 / 2 |
| strand-examples | main / test | 0 / 0 |
| strand-integration-test | test | 165 |
| strand-load | main / test | 109 / 48 |
| strand-netty | main / test | 242 / 188 |
| strand-nio | main / test / testFixtures | 110 / 0 / 35 |

Largest PMD groups are `UnnecessaryWarningSuppression` 165, `AvoidCatchingGenericException` 116, `TooManyMethods` 112, `OnlyOneReturn` 109, and `LoosePackageCoupling` 103. SpotBugs is led by `THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION` 254, `BC_UNCONFIRMED_CAST_OF_RETURN_VALUE` 36, `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` 36, `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` 35, and `SIC_INNER_SHOULD_BE_STATIC_ANON` 33.

`AtLeastOneConstructor` is active in main and excluded only from test, testFixtures, and JMH where their implicit constructors are required. `LocalVariableDeclarationShouldBeAtStartOfBlock` remains excluded globally; Error Prone `InitializeInline` stays active. Javac still emits the approved JSpecify `unknown enum constant ElementType.MODULE` metadata warning. Exact locations are in [the PMD TSV](issue-512-pmd-current.tsv), [the SpotBugs TSV](issue-512-spotbugs-current.tsv), and [the Error Prone TSV](issue-512-error-prone-current.tsv).

### 2026-12-02 focused PMD cleanup

The API cleanup removed obsolete `AtLeastOneConstructor` and `LocalVariableDeclarationShouldBeAtStartOfBlock` suppressions and their policy exceptions. The API exception test now throws the constructed exception while checking its resource snapshot, clearing its SpotBugs finding. API tests, PMD and SpotBugs report checks, `checkPolicyExceptions`, and Spotless passed. API now has zero PMD, SpotBugs, and Error Prone findings. The current source-set TSVs contain 1,157 PMD and 546 SpotBugs findings across the latest reports; other source sets retain the successful full `deployTest` capture above.

Made 18 branch-assigned locals `final` in core and conformance code. The full core and conformance test suites, both refreshed PMD reports, `checkPolicyExceptions`, and Spotless passed. Core main fell from 90 to 79 findings; conformance test fell from 136 to 129. The 21 available reports then contained 1,103 findings and zero XML parse errors.

Reordered 23 negated `if`/`else` conditions to satisfy `ConfusingTernary`, removed two overwritten local initializers, and recorded one exact `UnusedAssignment` exception for `UnitSlicer.wantedLength`, which the caller reads after `consumeUnit` returns. Core, conformance, and Netty tests passed; refreshed PMD, `checkPolicyExceptions`, and Spotless passed. The latest 21 reports contain 1,082 findings, zero `ConfusingTernary`, zero `LocalVariableCouldBeFinal`, and zero `UnusedAssignment` findings.

Shortened 14 overlong identifiers without changing serialized JSON keys or values. Conformance, integration, load, and Netty full test suites passed; their PMD reports, `checkPolicyExceptions`, and Spotless passed. The refreshed inventory contains 1,068 findings and zero `LongVariable` findings.


Removed duplicate literals from load production code by naming repeated CLI options and JSON metric keys. Moved fields before nested types and methods in the conformance, Netty, and integration test helpers, and in Netty `ConnectionEngine`'s inbound/outbound state classes. `FrameKind` names repeated conformance field keys. `VectorSchema`, `StepKind`, `EventKind`, and `NioVectorRunner` now reuse constants for repeated JSON field names; this removed 11 more findings without changing field values. These edits changed declarations only; method and static-block bodies stayed unchanged. Exact-scope `PMD.UseConcurrentHashMap` exceptions preserve ordered or connection-owned maps in `OwnRequestLedger`, `Endpoint`, `LivenessTimers`, `ConnectionEngine`, budget holders, and the conformance parser. Those maps do not need concurrent mutation; budget `EnumMap`s initialize once and stay structurally read-only. Method-level exceptions cover the local CLI option maps and shutdown summary map. Each exception expires on 2027-02-23.

Repeated non-fixture values now use named constants in test logic and fixtures. Exact class exceptions preserve independent repeated wire fields in `FrameKindTest` and `EndpointDeferredAuthenticationTest`; the four existing fixture exceptions remain in `LoadCliTest`, `VectorLoaderTest`, `VectorRunnerTest`, and `EndpointTest`. Each `PMD.AvoidDuplicateLiterals` exception expires on 2027-02-23. The latest 21 reports contain zero `AvoidDuplicateLiterals` findings.

Focused tests passed for load CLI/soak/matrix/resource output, core Endpoint and ledger behavior, conformance frame/vector/loader/requirement-index/spec coverage, and Netty engine/transport/TLS/WebSocket cases. Latest batch passed 50 load tests, 763 conformance tests (1 existing skip), 33 `OwnRequestLedgerTest` cases, and 430 Netty tests; all had zero failures or errors. The focused duplicate-literal batch and `checkPolicyExceptions` and Spotless passed. The latest annotation batch cleared all 40 `UseConcurrentHashMap` findings in refreshed reports. Core, conformance, and integration PMD reports contain 75, 136, and 169 findings; Netty test has 189. The full `deployTest` gate and final SpotBugs/Error Prone refresh remain outstanding.

### 2026-12-02 OnlyOneReturn cleanup

Removed all 46 `OnlyOneReturn` findings in conformance tests with behavior-preserving control flow and reran the full conformance suite. Refactored the core utility, `Endpoint`, `UnitSlicer`, and `OwnRequestLedger` methods; the full core suite, `pmdMain`, `checkPolicyExceptions`, and Spotless passed. Core main PMD fell from 113 to 90 findings and has zero `OnlyOneReturn` findings. That intermediate 21-report inventory contained 1,183 findings and zero XML parse errors. At that point, remaining `OnlyOneReturn` findings were concentrated in Netty main (74), NIO main (67), Netty tests (16), NIO test fixtures (14), integration tests (14), load main (11), and core tests (6). The full `deployTest` acceptance gate and final SpotBugs/Error Prone refresh remain outstanding.

Refactored simple `OnlyOneReturn` findings in shutdown checks, released completion, connection cancellation, TLS, TCP selector waits, WebSocket handling, and prepared-handler claims. Full Netty and NIO tests passed across both batches; `checkPolicyExceptions` and Spotless passed. Their main PMD totals fell from 275 to 253 and 148 to 116. The latest 21 reports contain 1,121 findings, including 127 `OnlyOneReturn` findings, and zero XML parse errors. Remaining `OnlyOneReturn` findings are concentrated in Netty main (47), NIO main (30), integration tests (14), Netty tests (16), NIO test fixtures (14), and core tests (6). The full `deployTest` acceptance gate and final SpotBugs/Error Prone refresh remain outstanding.

Removed the 11 load-main `OnlyOneReturn` findings from measurement, parsing, observation, and Git metadata helpers. Full load tests, PMD main/test, `checkPolicyExceptions`, and Spotless passed. Load-main PMD fell from 59 to 51 findings. The latest 21 reports contain 1,121 findings, zero load-main `OnlyOneReturn` findings, and zero XML parse errors. The full `deployTest` acceptance gate and final SpotBugs/Error Prone refresh remain outstanding.

### 2026-12-01 constructor-rule conflict review

Restored `AtLeastOneConstructor` in main after the earlier global exclusion. A TestKit regression confirms that test and testFixtures omit only this rule; main still reports it, and `UnnecessaryConstructor` remains enabled in every source set. The fresh PMD reports show 22 main findings across five reports and 10 more in JMH state classes. `UnnecessaryConstructor` and `UncommentedEmptyConstructor` remain active, and Error Prone `InitializeInline` remains selected. The precise current locations are in the PMD TSV.

### LawOfDemeter findings in connection engines

The earlier `ConnectionEngine` review found real boundary violations: engines navigated nested owner settings and directly mutated the `ConnectionParams` carrier. Similar leaks appeared in startup, shutdown, Netty promise creation, and WebSocket upgrade state. These now use operations owned by `CommonSettings.Common`, `ConnectionParams`, or `WebSocketWire`. TLS adapters also keep engine/session queries behind private protocol operations. Core request records and Outbox nodes now expose owner operations; load configuration values use unit-specific accessors. Necessary JDK and child-process metadata calls have narrow expiring exceptions. The latest 21-report inventory has zero `LawOfDemeter` findings across all modules and source sets. [PMD rule details](https://pmd.github.io/pmd/pmd_rules_java_design.html#lawofdemeter)

Core, NIO, and Netty test runs, the isolated load stall rerun, main SpotBugs verifiers, PMD report checks, `checkPolicyExceptions`, and `spotlessCheck` passed in their recorded runs. The latest full load test rerun passed after an earlier timing failure. The latest all-module reports have 306 core main, 179 core test, 22 core testFixtures, 795 conformance test, 181 load main, 42 load test, 152 NIO main, 449 NIO test, 52 NIO testFixtures, 494 Netty main, and 1,080 Netty test findings. Production main reports have zero `LawOfDemeter` findings. Exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).

`LocalVariableDeclarationShouldBeAtStartOfBlock` is excluded globally, and Error Prone `InitializeInline` remains enabled. No source suppression or `@PolicyException` entries remain for either rule.

Rewrote 14 confusing ternary expressions as equivalent positive-condition branches. The latest focused reports contain zero `ConfusingTernary` findings and 6,799 PMD findings overall, down from 6,952. API, core, conformance, examples, load, Netty, NIO, and integration tests passed. `ShortMethodName` fell from 24 to zero: four test-only `cf` adapters and unused `EndpointDriver.of` were renamed, and 19 exact factory/identifier methods have expiring exceptions. Thirteen `ArrayIsStoredDirectly` findings were verified as owned-array transfers or private test buffers; exact constructor-level exceptions expire on 2027-02-23. All 21 available PMD XML reports parse with zero processing errors. The latest focused runs refreshed 16 managed source sets; the other three use their latest available reports.

Moved 101 literal-first string comparisons to `Objects.equals(value, constant)` after the change exposed Error Prone `YodaCondition` warnings. Fresh reports show zero `LiteralsFirstInComparisons`; forced compilation shows zero Error Prone checker warnings.

The deploy-test shared verifier also had two `InitializeInline` suppressions from the earlier PMD conflict. Its manifest lookup now initializes locals at declaration. The full four-consumer run passed: all Gradle and Maven classpath/modulepath consumers reported zero PMD and SpotBugs findings, and the javac warning baselines matched (zero classpath diagnostics and the existing four modulepath `requires-automatic` diagnostics).

Reformatted 52 PMD-reported large numeric literals with digit separators, preserving their values. Fresh PMD reports for all 19 managed source sets reduced the total from 7,299 to 7,247; the current location TSV was regenerated from those reports.

Removed three Java 8-compatible `UseDiamondOperator` findings. Replaced the build-logic anonymous condition with a named class because build-logic cannot depend on the API annotation without a cycle. Added expiring, method-scoped `@PolicyException` records at the other three Java 8 anonymous-class sites. PMD `UseDiamondOperator` stays enabled; current reports show zero findings for it.

Also removed one `AppendCharacterWithChar` finding. Moved all 101 string comparisons to `Objects.equals(value, constant)` so PMD `LiteralsFirstInComparisons` and Error Prone `YodaCondition` both report zero.

Changed wrong-scope `ConnectionLimits.get` and unconfigured `OwnerLimits.get` failures from `NullPointerException` to `IllegalArgumentException`. A regression test first reproduced the wrong exception type, then passed after the fix.

Further behavior-preserving edits cleared 17 PMD findings across conformance, core, load, Netty, and integration tests. A combined append first triggered Error Prone `StringConcatToTextBlock`; the Java 8-compatible single literal now compiles without checker warnings. Core, conformance, load, Netty, and integration test suites passed after these edits.

Replaced ten Java 8 `trim().isEmpty()` checks with a character scan that preserves `String.trim()` semantics without allocating a trimmed copy. A jqwik property compares the helper with `String.trim()` for 500 generated strings; the focused property and policy-rule tests pass. Fresh reports show zero `InefficientEmptyStringCheck` findings.


Focused PMD cleanup refreshed the affected source sets and reduced the current inventory to 6,952 findings. The three Java 8 anonymous-class exceptions remain method-scoped and expiring; the build-logic site uses a named condition class. Two relay fixtures now manage their sockets with try-with-resources. Error Prone’s Java 9 resource-reference suggestion is narrowly suppressed at those Java 8 sites; two fixture close methods retain ordered nested cleanup with exact PMD exceptions. Small cleanups also removed findings for parameter reassignment, hard-coded loopback strings, logging guards, naming, constructors, and switch structure. All 19 managed PMD reports parse with 0 processing errors. The latest batch also removed findings for `UseProperClassLoader`, `AvoidReassigningLoopVariables`, `EmptyControlStatement`, `UnusedFormalParameter`, `UnnecessaryModifier`, `EmptyCatchBlock`, `ImplicitFunctionalInterface`, `SingularField`, `MissingStaticMethodInNonInstantiatableClass`, `AvoidAccessibilityAlteration`, `AvoidStringBufferField`, `ExceptionAsFlowControl`, `UnusedAssignment`, `CompareObjectsWithEquals`, and exact integer validation. Six intentional state and test seams have expiring, declaration-scoped `@PolicyException` records. A compile-only API annotation dependency lets core record identity-semantics exceptions without adding a runtime API dependency. `final` was removed from declared try-with-resources variables because Java makes those variables implicitly final. A public-client regression test now verifies that optional Netty codecs load through the thread context class loader.

### SpotBugs current findings by module and source set

| Module | Source set | Findings |
|---|---|---:|
| All managed and consumer source sets | — | 0 |

All 21 current reports contain no findings, report errors, or missing classes. The Netty test report exposed three unconfirmed casts after its refresh; typed AssertJ assertions and a checked SSL socket type guard removed them. Netty tests and SpotBugs verification passed. The two deploy-test consumer reports remain from the latest full deployTest run. A refreshed conformance report exposed one P2 nullable-return dereference in VectorSchema.crossCheck; caching onlyOnTransport() once removed it. The conformance suite, SpotBugs verifier, PMD report verifier, and Spotless passed.

### JMH SpotBugs setup findings

SpotBugs reported eight `UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR` findings across six JMH benchmark classes. JMH assigns these fields from `@Setup` before benchmark methods run; SpotBugs checks constructors and misses that lifecycle. The exact findings are covered by seven field suppressions: `DeadlineExpiryBenchmark.Background.endpoint`, `OutboxBenchmark.clock`, `ReceiveBigFrameBenchmark.pieces`, `ReceiveRequestFramesBenchmark.servers` (two findings), `RespondBenchmark.server`, `RespondBenchmark.streamIds`, and `WriteCompletionBenchmark.endpoint`. Each suppression has a matching `@PolicyException` reviewed by 2027-02-23. The refreshed JMH report has zero findings.

### Error Prone current findings

Forced compilations covered 17 root Java source sets plus build-logic main and test, for all 19 managed sets. They emitted zero Error Prone checker diagnostics. Remaining javac output was limited to the known `unknown enum constant ElementType.MODULE` metadata warning from JSpecify annotations; it is not an Error Prone finding. The current Error Prone TSV has a header and no diagnostic rows.
The exact current locations are in [PMD TSV](issue-512-pmd-current.tsv), [SpotBugs TSV](issue-512-spotbugs-current.tsv), and [Error Prone TSV](issue-512-error-prone-current.tsv). #512 remains open until unresolved warnings and report errors reach zero.

### Integration Error Prone import cleanup

Replaced fully qualified names with imports and simple names across 40 integration-test files. Added braces to the 60 flagged single-statement branches. `UnnecessarilyFullyQualified` and `MissingBraces` both dropped to zero in integration tests. Added package null marking and nullable annotations, marked fluent returns, and now observe all 17 ignored futures. `Peer.connectLater` propagates its composed connection stage; shutdown tests assert the expected exceptional deadline result; Netty output tests await writes or report asynchronous failures. The focused tests passed (9 cases), and fresh reports show 1,669 PMD and 50 Error Prone findings in this source set. The integration PMD report verifier passed.

### Netty focused cleanup

Narrowed broad throws clauses across Netty test helpers and callers. Replaced unsafe test casts, checked latch timeouts, synchronized shared event records, and made test callbacks static. A regression test verifies interrupted waits restore the interrupt flag; two more cover duplicate resource-return claims. SpotBugs fell from 136 test findings to zero. Main and test reports have no findings, report errors, or missing classes. PMD reports 1,167 main and 3,922 test findings. Error Prone now reports zero warnings in both Netty source sets: fluent APIs declare `@CanIgnoreReturnValue`, and expected cleanup failures use FINE logging.

All 425 Netty tests passed with zero failures, errors, or skips. `:strand-netty:check`, `testWithoutCodec`, report verifiers, `verifyDependencies`, `checkPolicyExceptions`, and Spotless passed. JaCoCo met its 90% line and branch thresholds. The full aggregate rerun now also passes; remaining PMD and Error Prone warnings are listed above.

### Core test and test-fixture cleanup

Narrowed broad throws clauses in three core tests. Replaced private reflection with a duplicate write-start behavior test. The core test-fixture authentication helper now uses a named implementation, has explicit nullable state, and exposes its fluent return contract through Error Prone annotations. No production code changed.

The focused tests passed, then the full core, Netty, and conformance suites passed: 589, 422, and 760 tests, with zero failures/errors and one existing conformance skip. Netty and conformance test sources compile with the fixture annotation dependency. Core test SpotBugs fell from 11 to 0; core test-fixture SpotBugs fell from 2 to 0. Core test-fixture PMD fell from 40 to 39, and core test PMD has zero SignatureDeclareThrowsException findings. Error Prone reports zero checker warnings in the refreshed core test-fixture source set.

### Conformance interruption handling

`NioVectorRunner.runPartialWriteCancellation` now declares its four checked exceptions. `NioVectorRunner.evaluate` handles `InterruptedException` separately, restores the interrupt flag, and returns a failed vector outcome. A regression test failed before the restoration, then passed. The full conformance suite passed with 761 tests, zero failures/errors, and one existing skip. Fresh conformance reports show 1,941 remaining PMD findings, zero SpotBugs findings, and 168 Error Prone warnings; `InterruptedExceptionSwallowed` is now zero. PMD/SpotBugs report gates, `checkPolicyExceptions`, and Spotless passed. The conformance entries in all three current TSVs now use these refreshed reports.

### Example test throws clauses

`TcpExamplesTest` now declares only the three checked exceptions from `ServerExample.start` and `TcpClientExample.run`. Its focused test, SpotBugs and PMD report gates, and Spotless passed. The fresh test SpotBugs report has zero findings; the current TSV now has 213 SpotBugs findings overall. The test source set retains 24 PMD findings.

The runnable examples now declare only `InterruptedException`, `ExecutionException`, and `TimeoutException` across all eight `SignatureDeclareThrowsException` sites. Two end-to-end example classes keep explicit imports required by Error Prone; exact class-level `PMD.ExcessiveImports` exceptions expire on 2027-02-23. `ServerExample` narrows generic catches to the failures its futures declare and closes its server with try-with-resources; one method-scoped exception preserves executor cleanup after fatal startup errors. `Outcome` keeps volatile only for callback-published peer identity; other results are thread-confined or read after their future completes. Field names no longer duplicate accessor names. Exact expiring exceptions cover the J2EE-only thread rule and Java 8 resources that are shut down in `finally`; the end-to-end Netty run keeps one cognitive-complexity exception. Test assertions now use shared assertion helpers, and the source-scanning tests retain small per-file allocations with method-scoped exceptions. The TLS test fixture coupling has one class-scoped exception. Example tests, PMD main/test reports, `checkPolicyExceptions`, and Spotless passed. Fresh reports contain zero main and test findings. The PMD TSV now has 6,744 rows across the latest available reports.

Renamed 22 private API value fields that duplicated accessor names; public accessors and behavior stay unchanged. Rewrote four extension-encoding index assignments to remove `AssignmentInOperand`. Removed two now-unneeded `PMD.DataClass` exceptions. Replaced API monitor synchronization with `ReentrantLock`, preserving atomic observation state and reservation updates. Kept expiring exceptions for enum-keyed/single-owner maps and public protocol constant names. API tests, PMD, SpotBugs, `checkPolicyExceptions`, and Spotless passed. Fresh API reports contain zero main findings and 180 test findings, with zero field-name, assignment-in-operand, generic-catch, and unnecessary-suppression findings. The PMD TSV now has 6,744 rows.

## Earlier acceptance rerun — 2026-11-28

The full `./gradlew deployTest --console=plain --no-parallel --rerun-tasks --no-build-cache` run completed successfully in 5m35s on 2026-11-28, ran 92 tasks, and ran all four independent consumers. It initially reported 29,706 PMD, 466 SpotBugs, and 3,369 Error Prone findings. The current location inventories incorporate the NIO required-final batch, the integration-test required-final batch, the build-logic report refresh, and earlier module-focused remediations. The full exact-source managed+consumer rerun remains outstanding after these changes. Passing a Gradle task graph means collection and consumer execution succeeded; it does not mean the warning totals below are zero.

| Tool | Managed findings | Managed reports | Analysis/report failures |
|---|---:|---:|---:|
| PMD | 22,988 | 19 | 0 report-processing errors |
| SpotBugs | 462 | 19 | 0 errors; 0 missing classes; priorities P1/P2/P3: 0/73/389 |
| Error Prone | 3,374 | 19 source-set compiler logs | 0 compiler errors; warnings remain |

The exact residual source locations are in [the current PMD TSV](issue-512-pmd-current.tsv), [the current SpotBugs TSV](issue-512-spotbugs-current.tsv), and [the current Error Prone TSV](issue-512-error-prone-current.tsv). These are assembled from the latest available reports/logs per module; the full exact-source acceptance run below remains the completion gate. Error Prone rows are separated by module and source set; the only four consumer javac diagnostics in the prior complete run were the existing modulepath `requires-automatic` entries below.

All four consumer modes passed: Gradle classpath, Gradle modulepath, Maven classpath, and Maven modulepath. Each consumer has zero PMD and SpotBugs findings. Classpath warning baselines matched at zero diagnostics; modulepath baselines matched at the same four checked-in #483 `requires-automatic` diagnostics on `module-info.java:2-5`. The warning baseline remains unchanged. Restoring `@NullMarked` to `StrandArtifactVerifier` removed its consumer Error Prone `AddNullMarkedToClass` warning; `requires static org.jspecify` keeps that annotation available to the modulepath compile without adding a fifth automatic-module warning.

## PMD

The main collection has 19 managed module/source-set reports and 34,715 findings. The two independent Gradle consumer reports add 78 findings (39 each); they are listed separately and do not change the 34,715 managed total. The source-location inventory includes all 21 reports.

| Module | Source set | Findings |
|---|---|---:|
| `build-logic` | `main` | 230 |
| `build-logic` | `test` | 91 |
| `strand-api` | `main` | 503 |
| `strand-api` | `test` | 420 |
| `strand-benchmark` | `jmh` | 270 |
| `strand-conformance` | `test` | 4,337 |
| `strand-core` | `main` | 1,910 |
| `strand-core` | `test` | 3,152 |
| `strand-core` | `testFixtures` | 99 |
| `strand-examples` | `main` | 353 |
| `strand-examples` | `test` | 54 |
| `strand-integration-test` | `test` | 3,428 |
| `strand-load` | `main` | 1,393 |
| `strand-load` | `test` | 421 |
| `strand-netty` | `main` | 2,681 |
| `strand-netty` | `test` | 6,825 |
| `strand-nio` | `main` | 2,218 |
| `strand-nio` | `test` | 5,619 |
| `strand-nio` | `testFixtures` | 711 |
| `deploy-test/gradle-classpath` | `main` (consumer) | 39 |
| `deploy-test/gradle-modulepath` | `main` (consumer) | 39 |

Largest PMD rules across the 19 managed reports (consumer rows remain in the TSV):

| Rule | Findings |
|---|---:|
| `LocalVariableDeclarationShouldBeAtStartOfBlock` | 9,110 |
| `LocalVariableCouldBeFinal` | 7,276 |
| `MethodArgumentCouldBeFinal` | 3,856 |
| `CommentRequired` | 3,747 |
| `CommentDefaultAccessModifier` | 2,018 |
| `LawOfDemeter` | 1,648 |
| `UnitTestContainsTooManyAsserts` | 1,170 |
| `CloseResource` | 559 |
| `DoNotUseThreads` | 465 |
| `FieldDeclarationsShouldBeAtStartOfClass` | 454 |
| `OnlyOneReturn` | 414 |
| `ShortVariable` | 405 |

Exact tool/module/source-set/rule/file/line/priority rows: [issue-512-pmd-first-capture.tsv](issue-512-pmd-first-capture.tsv) (34,793 rows).

## SpotBugs

All 19 reports parsed; 549 findings, 0 report error elements. Priorities: 12 P1, 141 P2, 396 P3.

| Module | Findings |
|---|---:|
| `build-logic` | 2 |
| `strand-api` | 1 |
| `strand-benchmark` | 8 |
| `strand-conformance` | 8 |
| `strand-core` | 53 |
| `strand-examples` | 13 |
| `strand-integration-test` | 70 |
| `strand-load` | 22 |
| `strand-netty` | 193 |
| `strand-nio` | 179 |

Largest bug types:

| Type | Findings |
|---|---:|
| `THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION` | 254 |
| `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` | 36 |
| `BC_UNCONFIRMED_CAST_OF_RETURN_VALUE` | 36 |
| `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` | 36 |
| `SIC_INNER_SHOULD_BE_STATIC_ANON` | 33 |
| `UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR` | 29 |
| `RV_RETURN_VALUE_IGNORED_INFERRED` | 14 |
| `URF_UNREAD_FIELD` | 14 |
| `EI_EXPOSE_REP` | 11 |
| `RV_RETURN_VALUE_IGNORED` | 9 |

Exact module/source-set/type/file/line/priority/class rows: [issue-512-spotbugs-first-capture.tsv](issue-512-spotbugs-first-capture.tsv) (549 rows).

## Error Prone

All 19 source-set logs were present. 3,726 checker diagnostics from 63 checkers were captured; 3,725 have source locations and one `MethodCanBeStatic` warning is source-less. No diagnostic truncation notice was present.

| Module | Source set | Warnings |
|---|---|---:|
| `build-logic` | `main` | 67 |
| `build-logic` | `test` | 22 |
| `strand-api` | `main` | 119 |
| `strand-api` | `test` | 89 |
| `strand-benchmark` | `jmh` | 33 |
| `strand-conformance` | `test` | 383 |
| `strand-core` | `main` | 130 |
| `strand-core` | `test` | 182 |
| `strand-core` | `testFixtures` | 14 |
| `strand-examples` | `main` | 64 |
| `strand-examples` | `test` | 9 |
| `strand-integration-test` | `test` | 441 |
| `strand-load` | `main` | 360 |
| `strand-load` | `test` | 63 |
| `strand-netty` | `main` | 254 |
| `strand-netty` | `test` | 645 |
| `strand-nio` | `main` | 224 |
| `strand-nio` | `test` | 567 |
| `strand-nio` | `testFixtures` | 60 |

Largest checkers:

| Checker | Warnings |
|---|---:|
| `Varifier` | 842 |
| `UnnecessarilyFullyQualified` | 661 |
| `AddNullMarkedToClass` | 495 |
| `Var` | 310 |
| `BooleanParameter` | 245 |
| `MissingJavadoc` | 162 |
| `CanIgnoreReturnValueSuggester` | 144 |
| `MissingBraces` | 103 |
| `VoidMissingNullable` | 99 |
| `ParameterMissingNullable` | 67 |
| `YodaCondition` | 66 |
| `RedundantNullCheck` | 63 |

Exact module/source-set/checker/file/line/diagnostic rows: [issue-512-error-prone-first-capture.tsv](issue-512-error-prone-first-capture.tsv) (3,726 rows).

## Scope exceptions authorized for this ticket

| Check | Scope | Reason | Approved by | Review by |
|---|---|---|---|---|
| Error Prone `UnnecessaryFinal` | Disable this one Error Prone checker; retain PMD `LocalVariableCouldBeFinal` and `MethodArgumentCouldBeFinal`. | Error Prone rejects the required `final` modifiers, so enabling both analyzers would make the same declaration both required and forbidden. | User decision recorded in #512 task instructions | 2027-02-23 |
| Error Prone `Var` | Disable this checker; retain PMD `LocalVariableCouldBeFinal` and `MethodArgumentCouldBeFinal`. | The checker discourages explicit `final` on locals and parameters, which conflicts with the required final policy. | User decision recorded in #512 task instructions | 2027-02-23 |
| Error Prone `Java8ApiChecker` | Disable only on `strand-load` `compileJava` and `compileTestJava` tasks. | `strand-load` deliberately compiles with `options.release = 25`, unlike product modules which target Java 8. The Java 8 API check is inapplicable to that JDK 25 harness; it remains enabled for every other module. | User decision recorded in #512 task instructions | 2027-02-23 |
| PMD `CommentDefaultAccessModifier` | Exclude this rule from PMD; the existing `AllowedJavaCommentsRule` continues to prohibit package-private comments. | The PMD rule requires comments on package-private declarations, which conflicts with STYLE-011. | User decision recorded in #512 task instructions | 2027-02-23 |
| PMD `UseDiamondOperator` | `DtoRecordTest.recordRule`, `TlsProbe.exchangeImpl`, and `TlsProbe.pressureImpl` only. | Java 8 rejects diamond syntax when creating anonymous classes; the separate build-logic occurrence uses a named class instead. | ppzxc (#512) | 2027-02-23 |
| Error Prone `TryWithResourcesVariable` | `PausableRelay.pump` and `NettyRealRig.pump` only. | Java 8 requires declared resource aliases; Error Prone's variable-reference form requires Java 9. | ppzxc (#512) | 2027-02-23 |
| PMD `UseTryWithResources` | `TcpFixture.close` and `TlsFixture.close` only. | Fixture-owned resources need Java 9 reference syntax to use try-with-resources without Error Prone warnings; explicit nested `finally` preserves close order. | ppzxc (#512) | 2027-02-23 |
| PMD `DoNotUseThreads` | `NettyWebSocketTest.webSocketCodecUsesTheThreadContextClassLoader` only. | The test temporarily changes the calling thread's context class loader to verify optional-codec discovery through the public API. | ppzxc (#512) | 2027-02-23 |
| Dependency verification allowlist | Permit `spotbugs-annotations:4.10.5` and its `jsr305:3.0.2` metadata on `strand-netty` and `strand-nio` compile classpaths, plus `strand-nio` test-fixture compile only. | Exact paired `@SuppressFBWarnings` / `@PolicyException` declarations need the annotation types at compile time; both remain absent from runtime and publication metadata. | ppzxc (#512) | 2027-02-23 |
| Dependency verification allowlist | Permit `spotbugs-annotations:4.10.5` on `strand-benchmark` JMH compile only. | The exact JMH field suppressions need the annotation type at compile time; it remains absent from benchmark runtime dependencies. | ppzxc (#512) | 2027-02-23 |
| Dependency verification allowlist | Permit `error_prone_annotations:2.52.0` on the `strand-netty` compile API only. | Public fluent builders expose `@CanIgnoreReturnValue`; publication metadata carries it at compile scope, never runtime scope. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `DMI_RANDOM_USED_ONLY_ONCE` | `EndpointOutboxOrderTest.scenario(long)` only. | This seeded generator is consumed repeatedly by a committed golden model; changing the draw sequence changes the golden trace digests. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `DMI_RANDOM_USED_ONLY_ONCE` | `EndpointTicketOrderTest.scenario(long)` only. | This seeded generator is consumed repeatedly by a committed golden model; changing the draw sequence changes the golden trace digests. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `EI_EXPOSE_REP2` | `ControlledPassage(Passage)` in NIO test fixtures only. | The wrapper must retain the exact active passage it delegates to; copying a transport resource would change its identity and behavior. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `EI_EXPOSE_REP` | `InMemoryPassage.Pair.first()` only. | Tests must operate on the first mutable endpoint of the connected in-memory pair. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `EI_EXPOSE_REP` | `InMemoryPassage.Pair.second()` only. | Tests must operate on the second mutable endpoint of the connected in-memory pair. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR` | Seven JMH fields in six benchmark classes; eight report findings. | JMH initializes benchmark state from `@Setup` before use; SpotBugs checks constructors only. | User approval in #512 conversation | 2027-02-23 |
| SpotBugs `SF_SWITCH_FALLTHROUGH` | `TlsOutputDriver.handshakeClient` and `TlsProbe.drive` only. | SpotBugs 4.10.5 reports fall-through although every handshake status branch ends with `break` and the default throws; the source control flow has no fall-through. | ppzxc (#512) | 2027-02-23 |
| PMD `AtLeastOneConstructor` | The 10 public JMH benchmark classes: `DeadlineExpiryBenchmark`, `OutboxBenchmark`, `ReceiveBigFrameBenchmark`, `ReceiveManySmallFramesBenchmark`, `ReceivePingBenchmark`, `ReceiveRequestFramesBenchmark`, `RespondBenchmark`, `ResponseConsumeBenchmark`, `TicketLookupBenchmark`, and `WriteCompletionBenchmark`. | JMH uses each valid implicit public no-arg constructor; adding explicit empty constructors triggers `UncommentedEmptyConstructor` and provides no behavior. | ppzxc (#512) | 2027-02-23 |
| PMD `AtLeastOneConstructor` | `test` and `testFixtures` source sets only. | JUnit test classes and reusable test fixtures use the implicit no-arg constructor; adding explicit empty constructors conflicts with `UnnecessaryConstructor` and `UncommentedEmptyConstructor`. All other PMD rules remain enabled. | ppzxc (#512 conversation) | 2027-02-23 |
| PMD `LongVariable` | `HelloParams.MAX_CONCURRENT_STREAMS_ID`, `DEFAULT_MAX_FRAME_SIZE`, `DEFAULT_MAX_CONCURRENT_STREAMS`, `MAX_FRAME_SIZE_UPPER_LIMIT`; `EndpointConfig.DEFAULT_FRAME_SIZE`; `Frames.AUTH_PARAM_CREDENTIAL_LIFETIME`; `Status.RESOURCE_EXHAUSTED` and `FAILED_PRECONDITION`; `Event.Kind.AUTHENTICATION_REQUIRED`; `OwnRequestLedger.RequestState.QUEUED_WITHOUT_NUMBER` and `NUMBERED_UNWRITTEN`. | These names preserve HELLO/status vocabulary, protocol event meaning, lifecycle states, parameter IDs, size limits, or frame-size meaning. Shortening them weakens the mapping to protocol terms or diagnostics. | ppzxc (#512) | 2027-02-23 |
| PMD `OnlyOneReturn` | `ConnectAttemptState.cancel`, `StrandServerChannel.doReadMessages`, `StrandVersion.codeSourceOf`, `StrandVersion.versionOf`, `LoadCli.execute`, and `LoadCli.table` only. | Cancellation and socket reads preserve lock and ownership; version lookup treats unavailable metadata as absent; CLI exits preserve error codes and validation boundaries. | ppzxc (#512) | 2027-02-23 |
| PMD `LocalVariableDeclarationShouldBeAtStartOfBlock` | Excluded globally; Error Prone `InitializeInline` stays enabled across all managed Java source sets. | User chose inline initialization. This fits the existing `final` and explicit-type policies and removes the conflict with block-leading declarations. | ppzxc (#512 conversation) | 2027-02-23 |
| PMD `CloseResource` | `TcpPassageContractTest.create`, `createBlockable`, and `TlsPassageTest.openPair` only. | These methods transfer loopback channels to passage objects; the shared contract or `@AfterEach` closes the owning passages. | ppzxc (#512) | 2027-02-23 |
| PMD `CloseResource` | `ConnectionEngineAttemptTest.silentPeerConnection`, `EngineRig.EngineRig`, `CoalescingPeer.close`, `RealRig.PausableRelay.acceptLoop` and `resetConnections`. | Passage/socket ownership transfers to the connection or relay cleanup path, which closes the resources. | ppzxc (#512) | 2027-02-23 |
| PMD `CloseResource` | Executor locals in five `SerialExecutorTest` methods, `NioStrandBuilderTest.anExecutorThatRejectsEvenTheProbeTaskIsRejected`, and `NioStrandShutdownTest.resourcesTerminatedDoesNotWaitForABlockingShutdownCallback`. | Java 8 does not expose `ExecutorService.close`; each test shuts the executor down in `finally`, before passing it to the test, or through teardown. | ppzxc (#512) | 2027-02-23 |
| PMD `CloseResource` | `NioStrandServer.listen` and `PartialWriteObservation.cancelAfterPartialWrite` only. | The listener takes ownership of its channel after registration; the partial-write helper closes connections and its executor in `finally`. | ppzxc (#512) | 2027-02-23 |
| PMD `UseTryWithResources` | `RealRig.PausableRelay.pump` only. | Closing the streams before checking the read exception changes socket state and can hide the transport failure; the `finally` block closes both sockets after the check. | ppzxc (#512) | 2027-02-23 |
| PMD `UnnecessaryModifier` | TWR test classes `TcpPassageTest`, `TcpPassageBranchTest`, `TcpPassageWriteBytesTest`, `TlsPassageEdgeTest`, `TlsPassageTest`, `NioSaturationTest`, `PreparationBytesAndIncomingStateTest`, and `PassageContract`; method-scoped NIO exceptions on `OwnerShutdownBranchTest` (two methods) and `InMemoryPassageContractTest.deliveriesHeldBackAreNotReadUntilReleasedTogether`. | Java makes try-with-resources variables implicitly final; the project still requires explicit `final` on locals. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `RV_RETURN_VALUE_IGNORED_BAD_PRACTICE` | `ControlledPassage.holdWakeups` and `InMemoryPassage.await` only. | The loops recheck their condition predicates and monotonic deadlines under lock; using the timed-wait result could return before newly readable data is observed. | ppzxc (#512) | 2027-02-23 |
| Java compiler warning `try` | `TcpPassageTest.closingWhileAWriteIsBlockedEndsTheWriteWithAnIoError`, `TcpPassageTest.closingWhileAwaitingEndsTheAwaitWithAnIoError`, `TlsPassageEdgeTest.wakeupShutdownOutputAndCloseReachTheTransport`, `TcpPassageWriteBytesTest.failsOnAClosedPassage`, and `PassageContract.closingEndsAnAwaitForWritabilityWithAnIoError`. | Each test explicitly closes a resource before scope exit to verify or trigger the expected behavior. | ppzxc (#512) | 2027-02-23 |
| PMD `UseVarargs` | `ConnectionEngineFailureTest.connectionWith` only. | The one-element array is an output holder, not a collection of optional arguments. | ppzxc (#512) | 2027-02-23 |
| PMD `SignatureDeclareThrowsException` | `ConnectionHandlerFactory.create`, `CredentialVerifier.verify`, and `RequestHandler.handle` only. | These callbacks must admit arbitrary checked application/provider failures so the engine can convert them into preparation, authentication, and request failures. | ppzxc (#512) | 2027-02-23 |
| PMD `TooManyMethods` | `BenchSupport` only. | Its package-private helpers share the benchmark endpoint/frame setup boundary; splitting them adds indirection without reducing complexity. | ppzxc (#512) | 2027-02-23 |
| PMD `AvoidDuplicateLiterals` | Skip string literals inside annotations; retain the rule for Java code. | Repeated `@SuppressFBWarnings` and `@PolicyException` metadata must match exactly. A regression test confirms repeated code literals still report. | ppzxc (#512) | 2027-02-23 |

PMD `CommentRequired` remains enabled for public/protected methods only. The PMD rule cannot express visibility-limited requirements for classes, fields, and enums; those are handled by the existing `PublicApiJavadocRule` for published sources. Package-private methods are left ignored by PMD. The existing custom comment rule still rejects package-private Javadocs and ordinary comments.

## Remediation in this branch

- Kept both PMD final rules enabled. The Error Prone `UnnecessaryFinal` and `Var` advice is disabled because both reject explicit final modifiers; their initial counts remain in the captured TSVs.
- Excluded PMD `CommentDefaultAccessModifier`; the custom `AllowedJavaCommentsRule` remains enabled. A focused test verifies package-private Javadocs still fail.
- Excluded only PMD `AtLeastOneConstructor` from `test` and `testFixtures` source sets. A TestKit regression confirms main retains the rule and all other test rules still report.
- Configured PMD `AvoidDuplicateLiterals.skipAnnotations` so repeated suppression and exception metadata does not trigger duplicate-literal warnings. Its regression test confirms duplicate literals in Java code still report.
- Configured `CommentRequired` for public/protected methods and retained the existing `PublicApiJavadocRule` for published API declarations.
- Fixed the reproduced SpotBugs null-path finding in `HandlerFailureLogSupport`: unqualified `log(...)` calls have no qualifier, so the shared PMD rule helper now skips them before reading source text. The regression test verifies PMD reports no processing errors.
- Changed both public `IncomingRequest.payload()` methods to return copies. The new NIO and Netty regression assertions were red for TCP and TLS before the fix; the refreshed SpotBugs main reports show `IncomingRequest` with zero findings.
- Rewrote the shutdown exception test action to explicitly throw the constructed exception. The assertion still fails if the constructor returns normally, and the refreshed API test report no longer contains `RV_EXCEPTION_NOT_THROWN`.
- Moved the open-loop `gaveUp` result into a local `Measurement` return value instead of a shared primitive field. The existing overload test remains green, and the refreshed load module main report no longer contains this `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` finding.
- Reused one seeded `Random` while creating the large test bodies in the Netty buffer ownership, Netty large body, and NIO large body tests. Their full echo checks remain green; all three files report zero SpotBugs findings.
- Moved Netty and NIO client preparation observer creation into static factories. Success and connection failure tests pass in both transports, and both refreshed main reports no longer contain `SIC_INNER_SHOULD_BE_STATIC_ANON` for the client observers.
- Kept the four async logging-test logger instances in static final fields for the lifetime of their test classes. The named JUL loggers are weakly referenced by OpenJDK; local references were insufficient for SpotBugs' lifetime analysis. All four handler-failure logging tests pass, and fresh Netty/NIO test reports no longer contain `LG_LOST_LOGGER_DUE_TO_WEAK_REFERENCE`.
- Removed the unread TLS flag from NIO `ConnectionParams` and all seven production/test call sites. The TLS-parameterized NIO usage test passes, and `ConnectionParams` has zero SpotBugs findings.
- Replaced discarded immutable `EndpointConfig.maxFrameSize(...)` results in both transport settings builders with a shared validation-only method. The validator checks the same inclusive protocol bounds, and its boundary test covers both accepted limits and both adjacent invalid values. Before the fix, SpotBugs reported `RV_RETURN_VALUE_IGNORED_INFERRED` at `strand-netty/.../CommonSettings.java:157` and `strand-nio/.../CommonSettings.java:153`; refreshed core/Netty/NIO reports now show zero findings in `EndpointConfig.java` and both `CommonSettings.java` files.
- Replaced ignored `File.delete()` results in `LoadTls.deleteTree` with `Files.delete`, which propagates failed cleanup as `IOException`. The fresh pre-fix SpotBugs report reproduced P2 `RV_RETURN_VALUE_IGNORED_BAD_PRACTICE` at `strand-load/.../LoadTls.java:71`; the nested temporary-tree test passes and the refreshed load main report has no instance of that rule.
- Scoped Error Prone `Java8ApiChecker` off only for `strand-load` compile tasks. The module convention sets `options.release` to JDK 25, so its 46 main and 10 test reports of Java 9+ APIs were valid for the harness target rather than Java 8 compatibility defects. A forced `:strand-load:compileJava :strand-load:compileTestJava` run succeeds with zero `Java8ApiChecker` warnings under `strand-load`; the checker remains enabled in other modules. The current Error Prone location inventory removes these 56 out-of-scope warnings and retains all other enabled checkers.
- Guarded `File.listFiles()` in `CoreKnowsNoUsageEnvironmentTest` with `Objects.requireNonNull` and included the class directory in the null failure message. The red test initially failed to compile because the checked `classFiles(File)` helper did not exist; after adding the guard, the missing-directory test verifies the exception type and path, and the refreshed core test report no longer flags `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` in that class.
- Typed `Outbox.Node.owner` as a nullable `OwnRequestLedger.Record`, its only assigned value, and made the nested `Record` package-visible for that internal type reference. This makes the `instanceof Record` check vacuous and removes it; `OwnRequestLedger.expiry` remains private. The ledger suite passes, the fresh core main report has no `BC_VACUOUS_INSTANCEOF`, and PMD main decreased by one without adding test findings.
- Fixed the conformance harness's invalid-root handling in `RequirementIndex.repositoryRoot(Path)`. Red evidence: the root-directory input `/` threw `NullPointerException` before the existing layout guard. The method now checks the parent before dereferencing it and raises the documented `IllegalStateException` including the invalid path. The focused regression passes; fresh conformance SpotBugs removes the `RequirementIndex` `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` instance, while conformance test PMD stays at 3,596 findings. The test uses the platform file separator and adds no PMD or SpotBugs findings.
- Extended `PolicyExceptionSuppressionRule` to pair `@SuppressFBWarnings.value` with a same-declaration `@PolicyException`; the annotation's `justification` is not treated as a rule ID. Unit tests cover matching and missing approvals. The TestKit analyzer test confirms that only the method with both annotations is suppressed while an unapproved control remains. Before the change, the missing-pair test failed because the policy gate reported zero violations for `@SuppressFBWarnings`.
- Kept the three seeded model `DMI_RANDOM_USED_ONLY_ONCE` instances scoped to the two golden-model `scenario(long)` methods using one `@SuppressFBWarnings` and one approved `@PolicyException` per method. The core test report fell from 45 findings to 42 and now has zero P1 findings; the golden trace tests pass unchanged.
- Replaced the single-use `Random` that filled the NIO TLS 100,000-byte payload with a fixed nonuniform byte pattern. The test still compares the complete echoed payload. NIO test SpotBugs fell from 125 findings to 124 and now has zero P1 findings.
- Added public/protected `///` Javadocs required by `PublicApiJavadocRule`; a TestKit regression confirms they pass while package-private Markdown Javadocs fail. `checkJavaComments` and `checkPolicyExceptions` pass after refreshing only the exact legacy suppression-baseline locations shifted by these comments.
- In NIO test fixtures, `TestMessages.firstMessage()` now checks the nullable initial output with an explicit path-specific message. `TestTls` now lazily initializes its three contexts through a JVM-safe nested holder, removing the lazy-init and static-monitor findings without changing the shared-context behavior.
- Earlier in the work, cleared JMH PMD diagnostics with narrow method exceptions and temporary `InitializeInline` suppressions. The later project-wide decision is recorded in the current inventory above: PMD's conflicting local-declaration rule is excluded, Error Prone stays active, and those suppressions and policy records are removed.

Focused verification after merging the current `ppzxc/spec-508` integration (including #514/#515) passed for the affected modules. The forced fresh NIO pass used `./gradlew :strand-nio:test --tests 'io.github.ppzxc.strand.nio.NioStrandUsageTest.incomingRequestExposesTypeExtensionsBodyConnectionAndEnded' :strand-nio:spotbugsMain :strand-nio:verifyPmdReports --rerun-tasks --no-build-cache --console=plain`; it reported 1,657 PMD findings in `main`, 5,129 in `test`, and 630 in `testFixtures`. For max-frame validation, core/Netty/NIO tests, main SpotBugs reports, and PMD report gates passed; the refreshed SpotBugs reports had 4/35/32 bugs respectively and zero report errors. The affected `EndpointConfig.java` and both `CommonSettings.java` files each have bugCount 0. The core PMD gate reported 1,360 main, 3,106 test, and 85 testFixtures findings. A Markdown Javadoc on the internal cross-module validator is recognized by PMD's public-method documentation check, compiles under the Java 8 release target, and introduces no `TraditionalJavadocToMarkdown` warning. The seven initial warnings for that Error Prone checker remain in the historical TSV. For recursive TLS keystore cleanup, `./gradlew :strand-load:test --tests 'io.github.ppzxc.strand.load.LoadTlsTest' :strand-load:spotbugsMain :strand-load:verifyPmdReports --rerun-tasks --no-build-cache --console=plain` passed; its fresh load SpotBugs report had 12 findings and zero report errors, with no `RV_RETURN_VALUE_IGNORED_BAD_PRACTICE`, and PMD reported 1,141 main and 412 test findings. The load test class uses `@NullMarked` and adds no new nullness suggestion. For the class-directory guard, `./gradlew :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.CoreKnowsNoUsageEnvironmentTest' :strand-core:spotbugsTest :strand-core:verifyPmdReports --no-build-cache --console=plain` passed; the refreshed core test SpotBugs report had 45 findings and zero report errors, with no `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` in the updated class. Core PMD remained at 1,360 main, 3,106 test, and 85 testFixtures findings. For ledger owner typing, `./gradlew :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.OwnRequestLedgerTest' :strand-core:spotbugsMain :strand-core:verifyPmdReports --rerun-tasks --no-build-cache --console=plain` passed; the refreshed core main SpotBugs report had 3 findings and zero report errors, with no `BC_VACUOUS_INSTANCEOF`. Core PMD reported 1,359 main, 3,106 test, and 85 testFixtures findings. For weak logger retention, the focused Netty/NIO logging tests, test SpotBugs reports, and PMD report gates passed under `./gradlew :strand-netty:test ... :strand-netty:spotbugsTest :strand-netty:verifyPmdReports :strand-nio:test ... :strand-nio:spotbugsTest :strand-nio:verifyPmdReports --rerun-tasks --no-build-cache --console=plain`. Fresh SpotBugs test counts are core 45, Netty 151, and NIO 125 (zero report errors); weak logger findings are now zero. Netty/NIO PMD test counts decreased to 6,176 and 5,125. At that point, four audited P1 instances remained: three seeded model `DMI_RANDOM_USED_ONLY_ONCE` findings and one NIO TLS payload finding. The focused run recorded below resolves all four. The load, Netty, API, and build-logic focused commands and their per-class findings are recorded in the task logs under `/tmp/strand-508.1AF4SO/`.

The focused fresh run for the seeded models and TLS payload used `./gradlew :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.EndpointOutboxOrderTest' --tests 'io.github.ppzxc.strand.core.internal.EndpointTicketOrderTest' :strand-core:spotbugsTest :strand-core:verifyPmdReports :strand-nio:test --tests 'io.github.ppzxc.strand.nio.internal.TlsPassageTest' :strand-nio:spotbugsTest :strand-nio:verifyPmdReports --rerun-tasks --no-build-cache --console=plain`. It passed: 42 core and 124 NIO test SpotBugs findings, zero report errors, and zero P1 findings; PMD counts were 1,359/3,106/85 for core main/test/testFixtures and 1,657/5,125/630 for NIO. The analyzer policy tests also passed with `./gradlew :build-logic:test --tests 'SpotBugsCheckTest' --tests 'io.github.ppzxc.strand.quality.PolicyExceptionSuppressionRuleTest' --console=plain`.

### Shared preparation transition

The first capture identified two outer `ConnectionEngine` `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` locations in each transport: Netty `failPreparation` and `becomeReady` (initial lines 1,027 and 1,038), and NIO `failPreparation` and `becomeReady` (initial lines 695 and 706). The competing paths both used a boolean check followed by a write. A deterministic red race test reproduced two terminal callbacks and two preparation-slot releases with that check-then-set gate.

Both engines now use the shared core-internal `PreparationState`: readiness or failure must win one atomic terminal compare-and-set, and preparation-slot release has its own atomic one-shot guard. Factory completion releases its task budget only after it wins activation; if failure wins, the prepared handler is disposed. The gate's production `finish()` and `releaseSlot()` methods are exercised by bounded two-contender races. The green tests observe one terminal winner, one slot callback, and no later duplicate release. No warning suppression or policy exception was added.

Forced focused verification used `./gradlew :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.PreparationStateTest' :strand-core:spotbugsMain :strand-core:spotbugsTest :strand-core:verifyPmdReports :strand-netty:test --tests NettyConnectAttemptTest --tests NettyEngineFailureTest --tests NettyStrandPreparationFailureTest :strand-netty:spotbugsMain :strand-netty:spotbugsTest :strand-netty:verifyPmdReports :strand-nio:test --tests NioConnectAttemptTest --tests ConnectionEngineAttemptTest --tests ConnectionEngineFailureTest --tests OwnerShutdownBranchTest :strand-nio:spotbugsMain :strand-nio:spotbugsTest :strand-nio:verifyPmdReports --rerun-tasks --no-build-cache --console=plain`. It completed successfully. All six refreshed SpotBugs reports parsed with zero report errors or missing classes and zero P1 findings. The outer-engine stale-write findings were removed; remaining `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` findings are in transport loop/stream state and outgoing entries.

| Module | SpotBugs main (P2) | SpotBugs test (P2) | Remaining main `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` | PMD main/test/testFixtures |
|---|---:|---:|---:|---:|
| `strand-core` | 0 (0) | 42 (31) | 0 | 1,357 / 3,106 / 85 |
| `strand-netty` | 7 (0) | 151 (11) | 0 | 2,037 / 6,173 / — |
| `strand-nio` | 4 (0) | 124 (2) | 0 | 1,653 / 5,123 / 630 |

Neither `PreparationState.java` nor `PreparationStateTest.java` adds a PMD finding. The focused compiler logs also contain no Error Prone diagnostic for either new file. The subsequent owner-thread audit, exact field exceptions, and owner-shutdown wake-up cleanup are recorded below. The table reflects refreshed focused reports after those changes, the byte-ownership fixes, and the independent NIO/Netty close views; all six main/test reports have zero errors or missing classes and zero main P1/P2 findings. The full managed and consumer report rerun remains outstanding.

### Outbound message byte ownership

SpotBugs identified `EI_EXPOSE_REP` on `OutboundMessage.readOnlyBytes()`: callers received the internal mutable byte array, so a caller could change bytes that the message would later send. `OutboundMessage.bytes()` already returned a clone. A regression test first failed when it mutated the `readOnlyBytes()` result and observed the changed byte through `bytes()`; `readOnlyBytes()` now returns a clone as well. The focused `OutboundMessageLengthTest` passes, and the refreshed core main SpotBugs report fell from 3 findings (2 P2) to 2 (1 P2), with no remaining `EI_EXPOSE_REP` in `OutboundMessage`.

Verification used `./gradlew :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.OutboundMessageLengthTest' :strand-core:verifyPmdReports :strand-core:verifySpotBugsMain spotlessCheck --console=plain --no-parallel`. It passed. Core PMD is 1,358 main / 3,106 test / 85 testFixtures; the new test added no PMD findings. The subsequent expiry-order fix removed the remaining core main P2.

### Expiry ordering contract

SpotBugs reported P2 `EQ_COMPARETO_USE_OBJECT_EQUALS` at `OwnRequestLedger.java:135` in `Expiry.compareTo`. The `TreeSet` order and comparator both use `(deadlineAt, ticket)`, but `Expiry` inherited identity equality. `Expiry.equals` and `hashCode` now use the same key pair, keeping the comparison and equality contracts aligned without changing TreeSet ordering. The existing equal-deadline test now asserts that distinct tickets both remain present and expire in ticket order.

The focused test `OwnRequestLedgerTest.equalDeadlineEntriesKeepTicketsDistinctAndJudgeByState` passed before and after the equality change. The red/green evidence for this static finding is the fresh SpotBugs main report: before the change, core reported this one P2; afterward `OwnRequestLedger` reports zero findings. `./gradlew :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.OwnRequestLedgerTest.equalDeadlineEntriesKeepTicketsDistinctAndJudgeByState' :strand-core:verifyPmdReports :strand-core:verifySpotBugsMain spotlessCheck --console=plain --no-parallel` passed with PMD unchanged at 1,358 / 3,106 / 85 and SpotBugs at one remaining core main P3, zero P2/P1, `errors=0`, and `missingClasses=0`.

### Inbound byte ownership

The first capture reported `EI_EXPOSE_REP` on Netty `WireMessage.bytes()` (`WireMessage.java:39`) and NIO `Inbound.data()` (`Inbound.java:54`). Both APIs returned mutable backing arrays, so callers could mutate a queued WebSocket message or transport input after receiving the value. Public byte-array factories now copy their inputs, and both accessors return copies. The transport decoders use package-private `binaryOwned` / `bytesOwned` factories only for fresh arrays they just allocated, retaining a single copy at each external boundary. `ConnectionEngine` uses `WireMessage.length()` so it does not clone a payload just to obtain its size.

Before the production change, the new mutation tests failed: changing the source or accessor result changed a later read (`[9, 8, 3]` instead of `[1, 2, 3]`). The tests now verify both input and accessor isolation in `WebSocketWireTest` and `TlsPassageTest`. The forced fresh command `./gradlew :strand-netty:test --tests 'io.github.ppzxc.strand.netty.WebSocketWireTest' :strand-nio:test --tests 'io.github.ppzxc.strand.nio.internal.TlsPassageTest' --tests 'io.github.ppzxc.strand.nio.internal.TcpPassageTest' :strand-netty:verifySpotBugsMain :strand-nio:verifySpotBugsMain :strand-netty:verifyPmdReports :strand-nio:verifyPmdReports spotlessCheck --console=plain --no-parallel` passed. The two `EI_EXPOSE_REP` findings disappeared; refreshed SpotBugs main reports are Netty 13 findings (6 P2) and NIO 10 (6 P2), with `errors=0`, `missingClasses=0`, and zero P1. PMD is Netty 2,037 main / 6,175 test and NIO 1,654 main / 5,123 test / 630 testFixtures.

### NIO release-stage ownership

The first capture reported P2 `EI_EXPOSE_REP` on `NioConnectAttempt.transportReleased()` (`NioConnectAttempt.java:27`): the accessor returned the internal `CompletableFuture` as a `CompletionStage`, whose `toCompletableFuture()` result callers could complete or cancel. A red regression completed one returned view and observed a fresh `transportReleased()` view already complete before transport teardown. The accessor now returns `released.thenApply(ignored -> null)`, giving each caller an independent dependent future. The regression verifies that completing one view cannot signal internal release, and that a later actual release completes a fresh view.

The regression was moved to `ConnectAttemptStateTest` after PMD showed five new violations when it was placed in the already-large `NioConnectAttemptTest`; the final test adds no PMD findings. The forced command `./gradlew :strand-nio:test --tests 'io.github.ppzxc.strand.nio.NioConnectAttemptTest' --tests 'io.github.ppzxc.strand.nio.ConnectAttemptStateTest' :strand-nio:verifySpotBugsMain :strand-nio:verifyPmdReports spotlessCheck --console=plain --no-parallel` passed. The NIO main report fell from 10 findings (6 P2) to 9 (5 P2), with `errors=0`, `missingClasses=0`, and zero P1. PMD remains 1,654 main / 5,123 test / 630 testFixtures.

### Netty listener close views

The first capture reported P2 `EI_EXPOSE_REP` on `Listener.closed()` (`Listener.java:58`): the public `Future<Void>` was the internal Netty `Promise`, so a caller could cast it back to `Promise` and complete the close signal before the listening socket was released. The red test did exactly that and failed because a fresh call to `closed()` was already complete. Each accessor call now returns an uncancellable Promise view that is completed from the internal signal. Completing one observer view cannot affect another view or shutdown bookkeeping; a view requested after the real close completes synchronously. The existing idempotence test now checks completion through repeated views instead of requiring reference identity.

The focused `NettyListenerCloseTest` passes, including the forged-view regression, post-close views, cancellation behavior, and socket release checks. `./gradlew :strand-netty:test --tests 'io.github.ppzxc.strand.netty.NettyListenerCloseTest' :strand-netty:verifySpotBugsMain :strand-netty:verifyPmdReports spotlessCheck --console=plain --no-parallel` passed; `./gradlew :strand-netty:spotbugsTest --console=plain --no-parallel` also passed its test report verifier. The refreshed main/test SpotBugs reports are 12 findings (5 P2) / 151 (11 P2), both with zero P1, errors, or missing classes. The `Listener.closed()` report disappeared. PMD is 2,037 main / 6,173 test; the changes added no PMD findings.

The fresh `:strand-netty:compileJava --rerun-tasks --no-build-cache` log has no `VoidMissingNullable` warning in `Listener`; it clears the four first-capture rows at `Listener.java:21,24,57,61`. The listener source added no Error Prone warning, and the compile output fell from 219 warnings immediately before the nullness correction to 211 afterward.

### Preparation failure cause identity

The first capture reported P2 `EI_EXPOSE_REP` on both public `PreparationFailure.cause()` methods (`PreparationFailure.java:26`). Existing API tests require the cause to be the original throwable instance (`isSameAs(boom)`) and callers inspect concrete failure types; wrapping or copying it would change the contract and lose subtype identity. Both accessors use method-scoped Java `@SuppressWarnings("EI_EXPOSE_REP")` paired with the exact `@PolicyException` approval. `config/spotbugs/exclude-filter.xml` excludes only that rule on those two exact methods; its TestKit regression confirms the matching accessor is filtered and an unfiltered control finding remains. This avoids emitting the CLASS-retained SpotBugs annotation into consumer-facing API classfiles. Each policy record has `approvedBy = "ppzxc (#512)"` and `reviewBy = "2027-02-23"`; no class-wide suppression was added.

The Netty and NIO connect-attempt and preparation-failure tests passed, including both original-cause identity assertions. `checkPolicyExceptions`, both modules' main and test SpotBugs verifiers, PMD report verifiers, and Spotless passed. The two cause exposures disappeared; refreshed SpotBugs main counts are Netty 11 findings (4 P2) and NIO 8 (4 P2), with zero P1, errors, or missing classes. Test reports remain 151/11 P2 and 124/2 P2. PMD is unchanged at Netty 2,037 / 6,173 and NIO 1,654 / 5,123 / 630.

### Empty idle-ping sentinel

SpotBugs reported P3 `PZLA_PREFER_ZERO_LENGTH_ARRAYS` at `LivenessTimers.java:180`: `idlePing` returned `null` when no ping was due. The red test changed the suppressed/no-interval result expectation from null to empty and failed on the old return. `idlePing` now returns a shared empty `NO_PING` array; `Endpoint` uses `length > 0` to decide whether to queue the ping and passes its existing `NO_BYTES` sentinel when the phase disallows idle pings. All `LivenessTimersTest` cases and the three Endpoint idle-ping tests passed.

Verification used `./gradlew :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.LivenessTimersTest' --tests 'io.github.ppzxc.strand.core.internal.EndpointTest.idlePingIsSentWhenNothingWasReceivedForTheIdleInterval' --tests 'io.github.ppzxc.strand.core.internal.EndpointTest.idlePingWaitsForTheAuthGate' --tests 'io.github.ppzxc.strand.core.internal.EndpointTest.idlePingContinuesWhileClosing' :strand-core:verifyPmdReports :strand-core:verifySpotBugsMain spotlessCheck --console=plain --no-parallel`. It passed with zero core main SpotBugs findings, `errors=0`, `missingClasses=0`, and PMD 1,357 main / 3,106 test / 85 testFixtures.

### Owner-confined transport state

SpotBugs reported 16 Netty and 14 NIO main-source `AT_STALE_THREAD_WRITE_OF_PRIMITIVE` instances. The exact methods and fields are listed below; the first-capture source locations remain in [the SpotBugs TSV](issue-512-spotbugs-first-capture.tsv).

| Module | Field (current declaration line) | Finding methods |
|---|---|---|
| Netty | `Loop.finished` (1360) | `abandon`, `abort`, `finishClosing`, `onClosed`, `step`, `transportFailed` |
| Netty | `Loop.abandoned` (1372) | `abandon` |
| Netty | `Loop.closedSeen` (1384) | `onClosed` |
| Netty | `Loop.transportGone` (1396) | `channelClosed`, `transportFailed` |
| Netty | `Loop.blocked` (1421) | `finishClosing`, `step` |
| Netty | `Loop.StreamInbound.inputPos` (1654) | `process` |
| Netty | `Loop.StreamOutbound.writingOffset` (1821) | `write` |
| Netty | `OutgoingEntry.reserved` (2269) | `finish`, `returnReservation` |
| NIO | `Loop.finished` (1085) | `abandon`, `finishClosing`, `onClosed`, `step`, `transportFailed` |
| NIO | `Loop.abandoned` (1097) | `abandon` |
| NIO | `Loop.closedSeen` (1109) | `onClosed` |
| NIO | `Loop.transportGone` (1121) | `transportFailed` |
| NIO | `Loop.inputPos` (1152) | `processInput`, `receive` |
| NIO | `Loop.inputStalled` (1163) | `processInput` |
| NIO | `Loop.writingOffset` (1184) | `writeOutputs` |
| NIO | `OutgoingEntry.reserved` (1588) | `finish`, `returnReservation` |

Each field has a field-level `@SuppressFBWarnings("AT_STALE_THREAD_WRITE_OF_PRIMITIVE")` paired with a same-field `@PolicyException` for that exact rule. The Loop/stream fields are confined to their owner: NIO loop methods run on the dedicated connection-owner thread, and Netty loop/stream methods run on the channel's EventLoop. External callers enqueue commands and do not read these fields. `OutgoingEntry.reserved` crosses from the API thread to the single command consumer through `ConcurrentLinkedQueue`; it is set before publication, and only that consumer reads or clears it. The preparation completion path was separately changed to an atomic one-winner gate because its terminal paths can race; it has no suppression.

All 16 exceptions record `approvedBy = "ppzxc (#512)"` and `reviewBy = "2027-02-23"`. A TestKit regression test first reproduced two stale-field warnings without annotations, then passed with the approved field suppressed and the unapproved control still reported. The focused checks `./gradlew checkPolicyExceptions :build-logic:test --tests 'PmdWarningsTest.AvoidDuplicateLiterals skips annotation metadata but checks code literals' --tests 'SpotBugsCheckTest.paired policy exception suppresses only the approved stale primitive field' :strand-netty:verifyPmdReports :strand-netty:verifySpotBugsMain :strand-nio:verifyPmdReports :strand-nio:verifySpotBugsMain --console=plain --no-parallel` passed. Refreshed SpotBugs main reports now have 14 Netty and 11 NIO findings, each with `errors=0`, `missingClasses=0`, zero P1 findings, and zero remaining stale-write instances. PMD reports contain Netty 2,037 main / 6,175 test and NIO 1,655 main / 5,124 test / 630 testFixtures findings.

### Additional owner-thread concurrency reports

Before the rule-specific exceptions, refreshed SpotBugs reports had three Netty warnings: `AT_NONATOMIC_64BIT_PRIMITIVE` on `Loop.finishDeadline`, and `AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE` on `StreamInbound.inputPos` and `StreamOutbound.writingOffset`. NIO had matching warnings for `Loop.finishDeadline`, `Loop.inputPos`, and `Loop.writingOffset`, plus two P3 `AT_UNSAFE_RESOURCE_ACCESS_IN_THREAD` reports on `ConnectionEngine.run` and `teardown` involving `openedPassage`.

| Module | Source set | Rule | SpotBugs report location before exception | Narrow target (current declaration/method line) |
|---|---|---|---|---|
| Netty | `main` | `AT_NONATOMIC_64BIT_PRIMITIVE` | `ConnectionEngine.java:2082`, `Loop.onClosed` | `Loop.finishDeadline` (1409) |
| Netty | `main` | `AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE` | `ConnectionEngine.java:1683`, `StreamInbound.process` | `StreamInbound.inputPos` (1654) |
| Netty | `main` | `AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE` | `ConnectionEngine.java:1831`, `StreamOutbound.write` | `StreamOutbound.writingOffset` (1821) |
| NIO | `main` | `AT_UNSAFE_RESOURCE_ACCESS_IN_THREAD` | `ConnectionEngine.java:987`, `run` | `run()` (992) |
| NIO | `main` | `AT_UNSAFE_RESOURCE_ACCESS_IN_THREAD` | `ConnectionEngine.java:1026`, `teardown` | `teardown()` (1044) |
| NIO | `main` | `AT_NONATOMIC_64BIT_PRIMITIVE` | `ConnectionEngine.java:1418`, `Loop.onClosed` | `Loop.finishDeadline` (1133) |
| NIO | `main` | `AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE` | `ConnectionEngine.java:1232`, `Loop.processInput` | `Loop.inputPos` (1152) |
| NIO | `main` | `AT_NONATOMIC_OPERATIONS_ON_SHARED_VARIABLE` | `ConnectionEngine.java:1294`, `Loop.writeOutputs` | `Loop.writingOffset` (1184) |

These fields are owner-confined. Netty sets and reads the loop and stream positions only from its channel EventLoop. NIO constructs and runs `Loop` inside the dedicated connection thread, which also opens and closes the passage. Other threads submit commands and call `openedPassage.wakeup()` only to interrupt selection; `TlsPassage.wakeup()` delegates to `TcpPassage.wakeup()`, which calls `Selector.wakeup()`. No external caller closes or otherwise drives the passage. I added exact field-level exceptions for the six owner-only fields and method-level exceptions for the two passage accesses. Each `@SuppressFBWarnings` rule has a matching `@PolicyException` with `approvedBy = "ppzxc (#512)"` and `reviewBy = "2027-02-23"`; no class-wide suppression was added. The existing suppression analyzer test confirms that the approved field is suppressed while its unapproved control still reports, and `checkPolicyExceptions` validates every rule/approval pair.

The policy parser regression now covers a multivalue `@SuppressFBWarnings`: both exact approvals pass, and omitting one approval produces one violation. The focused commands `./gradlew :build-logic:test --tests 'io.github.ppzxc.strand.quality.PolicyExceptionSuppressionRuleTest.multipleSpotBugsRulesEachHaveAnApproval' --tests 'io.github.ppzxc.strand.quality.PolicyExceptionSuppressionRuleTest.missingApprovalForOneSpotBugsRuleFails' :build-logic:pmdTest spotlessCheck --console=plain --no-parallel` and `./gradlew :build-logic:test --tests 'SpotBugsCheckTest.paired policy exception suppresses only the approved stale primitive field' --tests 'io.github.ppzxc.strand.quality.PolicyExceptionSuppressionRuleTest' :strand-netty:test --tests NettyConnectAttemptTest --tests NettyEngineFailureTest --tests NettyStrandPreparationFailureTest :strand-nio:test --tests NioConnectAttemptTest --tests ConnectionEngineAttemptTest --tests ConnectionEngineFailureTest --tests OwnerShutdownBranchTest --console=plain --no-parallel` passed. The policy test source remains at its existing 88 PMD findings; the two added assertions introduce no PMD findings.

The focused command `./gradlew checkPolicyExceptions :strand-netty:verifySpotBugsMain :strand-nio:verifySpotBugsMain :strand-netty:verifyPmdReports :strand-nio:verifyPmdReports spotlessCheck --console=plain --no-parallel` passed. The eight owner-thread reports disappeared; refreshed main SpotBugs counts fell from 17 to 14 in Netty and 16 to 11 in NIO, with zero report errors, missing classes, P1 findings, or remaining stale-write findings. PMD counts were unchanged at Netty 2,037 / 6,175 and NIO 1,655 / 5,124 / 630.

### TLS wrapper ownership

The first SpotBugs capture reported P2 `EI_EXPOSE_REP2` on both `TlsPipe` constructor references (`TlsPipe.java:44-45`) and both `TlsPassage` constructor references (`TlsPassage.java:30-31`). These are ownership transfers: Netty `ConnectionEngine` creates the per-connection `SSLEngine` and supplies its private channel write sink to `TlsPipe`; NIO `PassageFactory` creates a `Passage` and fresh engine and transfers both to `TlsPassage`. The wrappers retain and use those references privately and expose neither reference through an accessor. Copying either object is not a valid alternative because each must remain the active per-connection transport/engine.

Each constructor now has only an exact `EI_EXPOSE_REP2` `@SuppressFBWarnings` paired with a matching `@PolicyException`; the reasons record the ownership handoff, `approvedBy = "ppzxc (#512)"`, and `reviewBy = "2027-02-23"`. The compile-only SpotBugs annotation dependency is also present on each module's test compile classpath so SpotBugs can resolve the annotations when test reports load main classes; it does not enter published runtime dependencies.

`TlsPipeTest`, `TlsPassageTest`, and `TlsPassageEdgeTest` passed. The focused command `./gradlew checkPolicyExceptions :strand-netty:test --tests 'io.github.ppzxc.strand.netty.internal.TlsPipeTest' :strand-netty:verifySpotBugsMain :strand-netty:spotbugsTest :strand-netty:verifyPmdReports :strand-nio:test --tests 'io.github.ppzxc.strand.nio.internal.TlsPassageTest' --tests 'io.github.ppzxc.strand.nio.internal.TlsPassageEdgeTest' :strand-nio:verifySpotBugsMain :strand-nio:spotbugsTest :strand-nio:verifyPmdReports spotlessCheck --console=plain --no-parallel` completed. `checkPolicyExceptions`, both modules' report-completeness verifiers, PMD report gates, and Spotless passed. SpotBugs reports have zero errors or missing classes; the two `EI_EXPOSE_REP2` findings per module are gone. Current SpotBugs main reports are Netty 9 findings (2 P2) and NIO 6 (2 P2); test reports remain Netty 151 (11 P2) and NIO 124 (2 P2). PMD is Netty 2,037 main / 6,173 test and NIO 1,654 main / 5,123 test / 630 testFixtures.

### Owner shutdown wake-up protocol

The focused SpotBugs reports had P2 `NN_NAKED_NOTIFY` on `OwnerShutdown.poke()` and `WA_NOT_IN_LOOP` on `OwnerShutdown.await()` in both transports. The notifications follow changes to predicates owned by other components: owner budget releases, listener termination, and unreleased-handler removal. Those callbacks acquire the shutdown monitor after the state change, so a signal cannot be lost between the supervisor's predicate check and its wait. The supervisor reevaluates termination and deadlines after wake-up; SpotBugs could not see that loop because the wait was extracted into a helper.

Both implementations now make the monitor condition explicit with a `changeVersion` guarded by the existing lock. Every wake signal increments the version before notifying. The supervisor snapshots it before checking termination and deadlines; the wait helper loops while the version is unchanged and recomputes remaining time from the existing absolute deadline after spurious wakes. This keeps timed and indefinite waits tied to the same owner events, handles spurious wakeups, and puts each `wait()` inside a loop. The obsolete `@SuppressWarnings("WaitNotInLoop")` annotations were removed; no SpotBugs or PMD exception was added.

The complete `NettyStrandShutdownTest`, `NioStrandShutdownTest`, and `OwnerShutdownBranchTest` suites passed, including the cases where unreleased handlers keep termination pending and their later removal wakes the supervisor. Verification used `./gradlew checkPolicyExceptions :strand-netty:test --tests 'io.github.ppzxc.strand.netty.NettyStrandShutdownTest' :strand-netty:verifySpotBugsMain :strand-netty:verifyPmdReports :strand-nio:test --tests 'io.github.ppzxc.strand.nio.NioStrandShutdownTest' --tests 'io.github.ppzxc.strand.nio.OwnerShutdownBranchTest' :strand-nio:verifySpotBugsMain :strand-nio:verifyPmdReports spotlessCheck --console=plain --no-parallel`. It passed. Both `NN_NAKED_NOTIFY` and `WA_NOT_IN_LOOP` findings disappeared from the refreshed main reports; Netty has 7 remaining findings (0 P2), NIO has 4 (0 P2), and both reports have zero errors, missing classes, and P1s. Test reports remain Netty 151 (11 P2) and NIO 124 (2 P2). PMD reports are Netty 2,037 main / 6,173 test and NIO 1,653 main / 5,123 test / 630 testFixtures.

### NIO required-final policy batch

The current NIO PMD reports contained 612 required-final findings in `main`, 1,813 in `test`, and 214 in `testFixtures` (2,639 total). I added `final` to the exact declarations reported by `LocalVariableCouldBeFinal` and `MethodArgumentCouldBeFinal`. The refreshed reports contain 1,036 main, 3,310 test, and 416 test-fixture findings; both required-final rule counts are zero in all three source sets.

Verification used `./gradlew :strand-nio:pmdMain :strand-nio:pmdTest :strand-nio:pmdTestFixtures :strand-nio:verifyPmdReports :strand-nio:test spotlessCheck --rerun-tasks --no-build-cache --console=plain --no-parallel`. The full NIO test suite, PMD report gate, and Spotless passed. The matching source-location inventory was refreshed from these reports.

### NIO test SpotBugs P2 findings

The refreshed NIO test report initially contained two P2 findings: an ignored timed `CountDownLatch.await` result in `IncomingRequestEndTest`, and `SF_SWITCH_FALLTHROUGH` in `TlsPassageTest.rawHandshake`. The test now fails explicitly if the release latch times out. The TLS method has an explicit exit from each handshake status; replacing the `switch` with equivalent `if` branches still produced the same SpotBugs warning, so it was restored and given a method-scoped `@SuppressFBWarnings` paired with `@PolicyException`. The reason records the exact SpotBugs 4.10.5 false positive; approval is `ppzxc (#512)` with review date `2027-02-23`.

`checkPolicyExceptions`, `IncomingRequestEndTest`, `TlsPassageTest`, the NIO test SpotBugs/PMD report gates, and Spotless passed. NIO test SpotBugs fell from 124 findings (2 P2) to 122 (0 P2), with zero report errors and missing classes. PMD remained at 1,036 main / 3,310 test / 416 testFixtures, with both required-final rules at zero. Four legacy suppression-baseline locations were updated only for line shifts in `ResultCompletion` and `TcpConnectorBranchTest`.

### NIO test-fixture SpotBugs findings

The refreshed NIO test-fixture report first had 15 findings (8 P2, 7 P3). `TestMessages.firstMessage()` dereferenced nullable `Endpoint.nextOutput()`; the helper now checks it with the message `fresh client emits its connection preface`. `TestTls` had lazy-static initialization and static-monitor findings on three accessors. Replacing mutable static fields and synchronized accessors with a nested lazy holder uses JVM class-initialization safety and returns the same shared contexts; its broad `throws Exception` finding is gone as well.

The remaining P2 reports were intentional mutable-resource sharing: the `ControlledPassage` constructor must retain the exact live transport, and `InMemoryPassage.Pair.first()` / `second()` must return the connected mutable endpoints to test callers. Each has a declaration-scoped source-retained `@SuppressWarnings` paired with a same-rule `@PolicyException` and an exact entry in `config/spotbugs/exclude-filter.xml`. This avoids a SpotBugs annotation reference in fixture class files; the filter controls remain in `SpotBugsCheckTest`.

`checkPolicyExceptions`, `:strand-nio:verifyDependencies`, the TLS tests, SpotBugs test-fixture report gate, PMD report gate, and Spotless passed under `./gradlew checkPolicyExceptions :strand-nio:verifyDependencies :strand-nio:spotbugsTestFixtures :strand-nio:verifySpotBugsTestFixtures :strand-nio:pmdTestFixtures :strand-nio:verifyPmdReports :strand-nio:test --tests '*Tls*' spotlessCheck --console=plain --no-parallel --no-build-cache`. The report now has 6 findings, all P3 `THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION`, with 0 errors and 0 missing classes. The P2 count fell from 3 after the null-path and holder changes to 0 after the exact sharing exceptions; test-fixture PMD fell from 416 to 406.

The benchmark batch was cherry-picked as `5f89448` from scratch commit `9a884f8`. `:strand-benchmark:compileJmhJava`, `:strand-benchmark:pmdJmh`, and `:strand-benchmark:spotlessJavaCheck` passed; JMH PMD findings fell from 65 to 0, and the compile contained no Error Prone findings. Javac emitted only two `ElementType.MODULE` metadata warnings, separately from the analyzer reports.

### Integration-test SpotBugs P2 findings

The focused integration-test report initially had three P2 findings: `AuthIntegrationTest.anonymousEstablishmentCompletesBetweenRealEndpoints` discarded `Peer.authenticated()`'s `OptionalLong`, and SpotBugs 4.10.5 reported `SF_SWITCH_FALLTHROUGH` in `TlsOutputDriver.handshakeClient` and `TlsProbe.drive`. The authentication test now asserts the anonymous credential lifetime is empty. Both TLS helpers have explicit `break` statements for all handshake statuses and a throwing default; the two exact method-scoped `@SuppressWarnings` declarations are paired with `@PolicyException` and exact SpotBugs filter matches. No filter or suppression covers other methods or rules.

The final focused command `./gradlew checkPolicyExceptions :strand-integration-test:test --tests 'io.github.ppzxc.strand.integration.AuthIntegrationTest' --tests 'io.github.ppzxc.strand.integration.netty.TlsBoundaryTest' :strand-integration-test:spotbugsTest :strand-integration-test:verifySpotBugsTest :strand-integration-test:pmdTest :strand-integration-test:verifyPmdReports spotlessCheck --console=plain --no-parallel --no-build-cache` passed. The current integration-test SpotBugs report has 69 findings, all P3, with 0 P1/P2, errors, and missing classes. PMD is 1,866 test findings, unchanged by this batch. The extra suppression metadata uses the existing `AvoidDuplicateLiterals.skipAnnotations` setting. This focused report is not a fresh aggregate acceptance run.

### Build-logic SpotBugs P2 finding

`PolicyExceptionArchRuleTest` used a nested helper named `CurrentException`, but the helper is a policy-annotated fixture class and does not extend `Throwable`. Renaming it to `CurrentPolicyType` preserves the expiry-policy test and removes the misleading exception-name finding without a suppression. The focused policy-rule tests, build-logic SpotBugs/PMD report gates, and Spotless passed. Both build-logic SpotBugs reports now have 0 findings, errors, and missing classes; PMD is 117 main / 66 test. The changed build-logic test sources also compile without the prior `AddNullMarkedToClass`, `StringConcatToTextBlock`, or Java-8-incompatible `Varifier` warnings in these files.

### Netty test SpotBugs P2 findings

The refreshed Netty test report had 11 P2 findings. `TestTls` had racy lazy-static and synchronized-accessor findings; it now uses a nested class-initialization holder with final context values and restores interruption if keytool setup is interrupted. `WebSocketWireTest` now checks that `pollWire()` produced bytes before frame parsing. `NettyWebSocketMessageTest` passes the bound port directly from setup to its peer helper instead of sharing a primitive field. The request-end test now checks both the handler start count and release-latch timeout. The fake WebSocket server catches only `IOException` and `GeneralSecurityException`, then surfaces those failures.

The full `:strand-netty:test` suite, `checkPolicyExceptions`, SpotBugs and PMD report gates, and Spotless passed. The first post-fix SpotBugs report had 152 findings, all P3, with 0 P1/P2, errors, and missing classes; the 11 P2s were gone. A follow-up narrowed the broad `throws Exception` declarations in `WebSocketWireTest` to `IOException` where needed and removed unnecessary throws declarations; `takeReceived` and `sendReset` in `NettyStrandIncomingEndTest` now declare `InterruptedException` and `IOException`. Both updated test classes passed with fresh SpotBugs/PMD gates and Spotless. The current Netty test SpotBugs report has 139 findings, all P3, with 0 P1/P2, errors, and missing classes. Netty PMD reports are 1,317 main / 4,017 test. These are focused module reports, not the final managed+consumer acceptance run.

### Load test and compiler remediation

The load module's focused tests exposed two concrete issues: trailing empty matrix inputs were not included in validation, and parse failures did not retain their cause. The branch adds regressions for both and fixes the parser and argument checks. It also clears safe Error Prone import, Yoda, braces, switch, and timing warnings without new policy exceptions. The cherry-picked commits are `020e64f` and `f848b9b` (source `17c3757`). Full `:strand-load:test`, SpotBugs main/test report gates, PMD report gate, and Spotless passed before the final assertion cleanup; the three focused tests plus PMD test report gate passed after it. Fresh reports are SpotBugs 12 main / 7 test (all P3, no errors/missing classes), PMD 665 main / 265 test, and 76 Error Prone warnings in the latest full load compile capture. This module's diagnostics remain open.

The first capture is diagnostic evidence, not an allow-baseline. The last full managed inventory recorded 22,988 PMD findings, 462 SpotBugs findings (including 73 P2), and 3,374 Error Prone warnings, but it predates later module batches and the focused changes above. Those counts are a checkpoint, not the current residual total. The zero-unresolved-diagnostics acceptance criterion remains open until a fresh complete `deployTest` confirms managed and all four independent consumer targets have zero findings, analyzer errors, and missing reports.

### Examples SpotBugs P2 findings

The examples main report had nine `URF_UNREAD_FIELD` P2 findings on `AppExampleSupport.Outcome` fields that are read by `AppExamplesTest`. Package-private accessors now make that intended test observation explicit; production output is unchanged and no suppression was added. The examples test report also had two `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` P2 findings in `ExamplesUseTheTransportModuleTest`; its path-extraction lambdas now check `Path.getFileName()` before use. A further three `Varifier` findings were removed by using one precompiled regex and eliminating Java-8-incompatible `var` suggestions.

The three focused commits are `9743bc6`, `0161bd5`, and `70a78da` (cherry-picked from `503307c`, `bc39727`, and `a4fa928`). The final batch narrowed two example main methods from broad `Exception` declarations to their exact checked exceptions. `AppExamplesTest`, `ExamplesUseTheTransportModuleTest`, examples PMD report verification, Spotless, and SpotBugs main/test report gates passed. The fresh main and test reports now each have 0 findings/errors/missing classes; examples PMD is 164 main / 24 test. These module-focused reports are not a fresh aggregate acceptance run.

### Core test SpotBugs P2 findings

The current core test report before this change had 24 findings (13 P2, 11 P3). One P2 `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` was an output required by `EndpointOutputProgressTest.disconnectAfterFullDeliveryIsUnknown`; that test now uses `Drive.nextOutput`, which gives a clear test failure if the endpoint unexpectedly emits no output. Twelve `RV_RETURN_VALUE_IGNORED_INFERRED` findings came from invalid `EndpointConfig` builder calls whose return values were intentionally unreachable because validation should throw. Each assertion now consumes the candidate configuration through a value assertion inside the expected-throw lambda. If validation stops throwing, the outer exception assertion still fails.

`EndpointTest` and `EndpointOutputProgressTest` passed. Verification used `./gradlew checkPolicyExceptions :strand-core:test --tests 'io.github.ppzxc.strand.core.internal.EndpointTest' --tests 'io.github.ppzxc.strand.core.internal.EndpointOutputProgressTest' :strand-core:spotbugsTest :strand-core:verifySpotBugsTest :strand-core:pmdTest :strand-core:verifyPmdReports spotlessCheck --console=plain --no-parallel --no-build-cache`. The fresh core test SpotBugs report has 11 findings, all P3, with 0 errors and 0 missing classes; P2 fell from 13 to 0. Core PMD remains 714 main / 1,790 test / 58 testFixtures, and the core test PMD count returned to its pre-change 1,790 after avoiding three new `LawOfDemeter` findings. This targeted run does not refresh the other managed reports or consumer modes.

### Netty client address cast P3 finding

The Netty main report had `BC_UNCONFIRMED_CAST` at `NettyStrandClient.connectAttempt` because the null-checked `Objects.requireNonNull(address, ...)` expression was used for the `instanceof` test, while the cast used the original parameter. The method now null-checks the parameter directly, tests that same parameter, and casts it only after the `InetSocketAddress` check. This preserves the null and unsupported-address failures while making the checked value flow explicit. The historical report row remains in the first-capture TSV.

`NettyConnectAttemptTest`, the Netty main SpotBugs and PMD report gates, `verifyPmdReports`, and Spotless passed under `./gradlew :strand-netty:test --tests 'io.github.ppzxc.strand.netty.NettyConnectAttemptTest' :strand-netty:spotbugsMain :strand-netty:verifySpotBugsMain :strand-netty:pmdMain :strand-netty:verifyPmdReports spotlessJavaCheck --console=plain --no-parallel --rerun-tasks --no-build-cache`. That refreshed report had 6 findings, all P3, with 0 P1/P2, errors, and missing classes; `BC_UNCONFIRMED_CAST` was gone. The next slice below also removes the remaining `PZLA_PREFER_ZERO_LENGTH_ARRAYS` finding. These are focused module reports, not the final managed+consumer acceptance run.

### Netty nullable WebSocket output sentinel

`MessageWire.pollWire()` used a nullable byte array to mean “no bytes queued.” The only engine consumer used null to stop flushing; WebSocket tests also asserted null after draining output. The tests were first changed to require empty arrays and failed in four no-output cases against the old implementation. The interface now returns non-null `byte[]`; `WebSocketWire` returns one shared empty array when no output is available, and `ConnectionEngine` returns from its flush loop before attempting to write an empty buffer. Encoded WebSocket frames remain non-empty.

`WebSocketWireTest` and `NettyWebSocketTest` passed with refreshed SpotBugs main/test and PMD main/test reports, report gates, and Spotless under `./gradlew :strand-netty:test --tests 'io.github.ppzxc.strand.netty.WebSocketWireTest' --tests 'io.github.ppzxc.strand.netty.NettyWebSocketTest' :strand-netty:spotbugsMain :strand-netty:spotbugsTest :strand-netty:verifySpotBugsMain :strand-netty:verifySpotBugsTest :strand-netty:pmdMain :strand-netty:pmdTest :strand-netty:verifyPmdReports spotlessJavaCheck --console=plain --no-parallel --rerun-tasks --no-build-cache`. At that stage, Netty main SpotBugs had 5 P3 findings and the other current P3s were broad exception declarations. Netty test SpotBugs had 139 P3 findings. PMD was 1,315 main / 4,017 test. The test total was unchanged. These were focused module reports, not the final managed+consumer acceptance run.

### Netty callback exception contracts

The remaining Netty main SpotBugs findings covered the three public callback interfaces' broad checked exceptions and `StrandServerChannel.doReadMessages` cleanup/rethrow. `ConnectionEngine` captures `Throwable` from factory and verifier callbacks and routes request-handler failures through its existing request failure path, so narrowing the callback contracts would reject valid checked application failures. Their method-level `@SuppressWarnings` entries are paired with `@PolicyException` records expiring 2027-02-23, and the SpotBugs filter matches only each exact callback signature and rule. `doReadMessages` was narrowed from `throws Exception` to `throws IOException`; after it closes an accepted socket, it intentionally rethrows the same runtime failure so Netty retains its event-loop failure behavior. That one exact method/rule is also paired with an expiring policy record and filter entry.

`checkPolicyExceptions`, the full `:strand-netty:test` suite, SpotBugs main/test and completeness verifiers, PMD main/test and report verifier, and Spotless passed under `./gradlew checkPolicyExceptions :strand-netty:test :strand-netty:spotbugsMain :strand-netty:spotbugsTest :strand-netty:verifySpotBugsMain :strand-netty:verifySpotBugsTest :strand-netty:pmdMain :strand-netty:pmdTest :strand-netty:verifyPmdReports spotlessCheck --console=plain --no-parallel --no-build-cache`. Fresh Netty main SpotBugs is 0 findings, errors, or missing classes. Test SpotBugs is 139 findings, all P3, with 0 P1/P2/errors/missing. PMD remains 1,315 main / 4,017 test. Adding the shared empty sentinel had shifted one pre-existing `WebSocketWire.start()` suppression ledger row from line 107 to line 109; only that exact source location was refreshed. The zero-unresolved target still needs the full managed and consumer acceptance run.

### NIO callback exception contracts

The NIO main SpotBugs report had three `THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION` findings on the public factory, verifier, and request-handler callback interfaces, plus `THROWS_METHOD_THROWS_RUNTIMEEXCEPTION` on `TcpConnector.await`. Narrowing the callback contracts would reject checked application failures that `ConnectionEngine` captures and reports through its existing preparation/request failure paths. Each callback suppression is attached to its exact method, paired with an expiring `@PolicyException` record, and matched by an exact class, method, parameter, and rule filter entry. `await` preserves the resolver's original runtime exception type and identity; its exact method/rule has the same paired policy record and filter. Existing tests assert identity for runtime verifier/factory failures and resolver runtime failures. The factory failure test now uses a checked `IOException` and asserts that the same exception reaches the reported preparation failure.


### Build-logic Java 8 and comment-policy conflicts

The custom comment gate already enforces the public API Javadoc scope and rejects package-private comments. PMD's `CommentRequired` built-in was excluded and then re-enabled with visibility properties; despite those settings, it still required comments on implicitly public methods nested in package-private interfaces such as `strand-load`'s `LoadConnection`. The built-in rule was removed from the enforced PMD set. The TestKit fixture now includes a package-private nested interface and asserts that PMD retains both final rules while no longer producing `CommentRequired`. `JavaStyleRulesTest` continues to prove that exposed public API declarations need Javadocs and package-private Javadocs remain forbidden. The NIO and Netty callback method contracts now have `///` Javadocs, which the custom public API gate requires.

Removed Java 9 `Set.of` calls from `HandlerFailureLogSupport` and `NullnessImportRule`, using direct set membership and Guava's immutable set factory respectively. Replaced `String.isBlank()` in `AllowedJavaCommentsRule` with the Java 8 `chars().allMatch(Character::isWhitespace)` check and added coverage for a license notice preceded by whitespace. Marked the custom rules and tests null-marked, added allowed Markdown Javadocs to public rule classes, and annotated nullable helper results. The policy and comment rule tests continue to cover accepted, rejected, and package-private cases.

The focused rule tests, `checkPolicyExceptions`, `checkJavaComments`, Spotless, build-logic SpotBugs verifiers, and PMD report completeness gate passed. Forced `:build-logic:compileJava` and `:build-logic:compileTestJava` then completed with zero Error Prone warnings. Current focused reports have PMD 118 main / 60 test with zero `CommentRequired` findings, and SpotBugs 0 main / 0 test with zero errors or missing classes. The exact refreshed build-logic PMD rows replace the prior build-logic rows in [the current PMD TSV](issue-512-pmd-current.tsv); build-logic Error Prone and SpotBugs rows are now empty in their current TSVs. The other modules and all four consumers still need a fresh full acceptance rerun after this shared PMD configuration change.

### NIO focused refresh after passage cleanup

The fresh NIO PMD reports contain 336 `main`, 862 `test`, and 63 `testFixtures` findings. Required-final rules, `AvoidUsingVolatile`, `AvoidLiteralsInIfCondition`, `AvoidDuplicateLiterals`, `AvoidUsingHardCodedIP`, `UseShortArrayInitializer`, `UseTryWithResources`, `CloseResource`, `UnnecessaryWarningSuppression`, `UncommentedEmptyMethodBody`, and `UnusedAssignment` are zero in all NIO source sets. The largest remaining groups are `LawOfDemeter` (183 main / 410 test / 1 testFixtures), `UnitTestContainsTooManyAsserts` (270 test), `DoNotUseThreads` (1 main / 98 test / 14 testFixtures), and `OnlyOneReturn` (69 main / 6 test / 14 testFixtures). The only `LoosePackageCoupling` finding was the `PassageWrapped` import; its class-scoped exception and the six internal imports in production classes `ConnectionParams` and `PreparationBytes` are now verified by fresh reports. `NioStrandPreparationFailureTest` now uses `AppFixture` for its stranger TLS context, removing its direct internal import. Exact current rows replace the NIO entries in [the current PMD TSV](issue-512-pmd-current.tsv); the other modules retain their latest available focused reports.

SpotBugs now has zero findings, report errors, and missing classes in all NIO source sets. Error Prone compilation reports zero NIO checker warnings in `main`, `testFixtures`, and `test`. The test-fixture SpotBugs warnings were reviewed: `ControlledPassage.recordRead` acquires and releases its lock on every path after moving lock acquisition outside the branch; `awaitBlockedWrites` now returns false when the timed wait expires. Method-scoped exceptions remain only where timed-wait return values are polling hints and predicate/deadline checks decide correctness.

The latest NIO validation passed: 416 tests, 0 failures, 0 errors, 1 skipped; test-source compilation also passed for `strand-integration-test`, `strand-examples`, and `strand-netty`. Current PMD reports contain 343 `main`, 865 `test`, and 59 `testFixtures` findings (1,267 total). The largest groups are `LawOfDemeter` (183 main / 410 test / 1 testFixtures), `UnitTestContainsTooManyAsserts` (270 test), `DoNotUseThreads` (1 main / 98 test / 14 testFixtures), and `OnlyOneReturn` (66 main / 6 test / 14 testFixtures). The only `LoosePackageCoupling` finding is the `PassageWrapped` import; class-scoped exceptions cover the six internal imports in `ConnectionParams` and `PreparationBytes`. SpotBugs has zero findings, errors, or missing classes. `checkPolicyExceptions` and Spotless passed. Error Prone still emits warnings in upstream and consumer modules, so the full #512 zero-warning acceptance remains open. The forced rerun used `./gradlew :strand-nio:test :strand-integration-test:compileTestJava :strand-examples:compileTestJava :strand-netty:compileTestJava :strand-nio:pmdMain :strand-nio:pmdTestFixtures :strand-nio:pmdTest :strand-nio:spotbugsMain :strand-nio:spotbugsTestFixtures :strand-nio:spotbugsTest checkPolicyExceptions spotlessJavaCheck --rerun-tasks --no-build-cache --console=plain --no-parallel`.

The approved `PassageWrapped` exception applies only to the shared NIO test fixture that exposes the internal passage wrapper to consumer-module tests. `:strand-nio:pmdTestFixtures`, root `checkPolicyExceptions`, and `:strand-nio:spotlessJavaCheck` passed. The fixture PMD count fell from 60 to 59; the latest NIO PMD total is 1,267 (343 main / 865 test / 59 testFixtures), with no remaining NIO `LoosePackageCoupling` finding. The current PMD TSV omits the suppressed import row. Error Prone warnings in upstream and consumer modules still keep full #512 acceptance open.

### Integration-test SpotBugs cleanup

`TlsProbe` and `TlsFixture` relied on casts from generic socket factory and channel types. Added runtime type checks before those casts, including cleanup if an SSL factory returns a non-SSL socket. Removed the unread `Rig.tls` field, made callback holders static, and replaced `Peer.log` synchronization with `CopyOnWriteArrayList`. The latest integration-test SpotBugs report has 59 findings, down from 69; cast, unread-field, unsafe synchronization, and non-static inner-class findings are gone. The report has zero errors or missing classes.

`TlsBoundaryTest` and `CoreTlsDeliveryTest` passed (6 and 10 cases); `MultiClientIntegrationTest` and `TransportFailureIntegrationTest` passed (4 each); `SaturationCrossFlowTest` and `TlsSaturationCrossFlowTest` passed (12 and 2); `CredentialCloseTest` and `ExecutorStallTest` passed (40 and 6). Every case passed. The SpotBugs, PMD, report-completeness, and Spotless tasks passed. SpotBugs still reports 41 broad exception declarations and 17 anonymous inner classes in this source set; PMD reports 1,796 findings. The JMH source set retains eight `UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR` findings because SpotBugs does not model JMH `@Setup` lifecycle. The latest integration-test rows replace older rows in [the current SpotBugs TSV](issue-512-spotbugs-current.tsv), [the current PMD TSV](issue-512-pmd-current.tsv), and [the current Error Prone TSV](issue-512-error-prone-current.tsv); full #512 acceptance remains open.

### Build-logic refresh — 2026-12-01

The focused rule tests, `:build-logic:pmdMain`, `:build-logic:pmdTest`, and `:build-logic:spotlessJavaCheck` passed. Build-logic test PMD is now zero; main PMD is nine: seven `AtLeastOneConstructor` and two `LooseCoupling`. Refactored the custom rules to remove `OnlyOneReturn` and complexity warnings, and narrowed date parsing to `DateTimeParseException`. The current PMD TSV contains all 4,675 findings from the 21 available reports.

The seven main-source `AtLeastOneConstructor` findings are custom PMD rules that rely on a public implicit constructor. A trial on `AllowedJavaCommentsRule` showed that an explicit public constructor removes that finding but triggers `UnnecessaryConstructor`. Declaring `NullnessImportRule`'s immutable set as `Set` triggers two Error Prone warnings; ArchUnit's `ArchRule.check` also requires `JavaClasses`. Narrow secondary-rule exceptions for these exact locations await the user's decision. The test-only `AtLeastOneConstructor` exclusion remains active.


### Test constructor rule decision — 2026-12-01

Excluded only PMD `AtLeastOneConstructor` from `test` and `testFixtures`; TestKit verifies main keeps the rule and other test rules remain active. Removed stale rule suppressions and matching policy exceptions from 45 NIO test files. The refreshed NIO test report has 449 findings and zero constructor-rule findings. The current PMD TSV contains 4,675 findings from all 21 reports.

### API test SpotBugs finding — 2026-12-01

The full SpotBugs refresh exposed `RV_EXCEPTION_NOT_THROWN` in `ShutdownDeadlineExceededExceptionTest`: the test constructed the exception inline inside AssertJ's throwable capture, so SpotBugs treated the newly created exception as discarded. The assertion now calls a helper that returns the exception, and checks the expected `IllegalArgumentException` with `assertThatThrownBy`. `:strand-api:test`, `:strand-api:pmdTest`, `:strand-api:spotbugsTest`, and `:strand-api:spotlessJavaCheck` passed; SpotBugs is back to zero findings across all 21 reports.


### Load role volatile state — 2026-12-01

Replaced `LoadGenRole` volatile sampling, phase, and measurement-window fields with `AtomicBoolean`, `AtomicInteger`, and `AtomicLong`. This preserves volatile read/write visibility while clearing four `AvoidUsingVolatile` findings. `:strand-load:test`, `pmdMain`, `pmdTest`, SpotBugs, `checkPolicyExceptions`, and Spotless passed. The main PMD report fell from 195 to 191; the current inventory contains 4,675 findings across 21 reports.


### Shared test-state atomics — 2026-12-01

Replaced shared volatile flags and references with atomic types in NIO load state, integration-test utilities, and Netty test fixtures. Their individual read/write visibility is preserved; no PMD suppressions were added. `:strand-load:test`, the full `:strand-integration-test:test` suite, and forced `:strand-netty:test --rerun-tasks` passed. Refreshed reports removed 17 `AvoidUsingVolatile` findings; PMD now has 4,675 findings across 21 reports and SpotBugs has zero findings or analysis errors across 21 reports.


### Remaining Netty test atomics — 2026-12-01

Changed five Netty test-fixture flags/references from `volatile` to atomics. Forced `:strand-netty:test`, `:strand-netty:pmdTest`, and `:strand-netty:spotbugsTest` passed; PMD test findings fell to 1,110. The 21-report inventory then had 4,675 PMD findings and zero SpotBugs findings.

Replaced the 12 Netty production `volatile` fields with atomic references or flags, preserving visibility and update behavior. `:strand-netty:test`, `:strand-integration-test:test`, Netty main/test PMD and SpotBugs, `checkPolicyExceptions`, and `spotlessJavaCheck` passed. Netty main findings fell from 511 to 499; that 21-report inventory had 4,663 PMD findings and zero SpotBugs findings or analysis errors.

Removed eight stale warning suppressions and eight explicit `final` modifiers from try-with-resources declarations. Added diagnostic messages to eight architecture-test assertions, removed excess static imports from two tests, and replaced three test-helper Law of Demeter field accesses with owner methods. Focused core and integration tests passed; the full Netty suite, PMD, SpotBugs, `checkPolicyExceptions`, and Spotless passed. The latest PMD inventory has 4,632 findings; all reports contain zero Law of Demeter findings.

Recorded PMD's `SignatureDeclareThrowsException` at three public Netty callback methods using the existing approval for checked callback failures; the Error Prone exceptions were already scoped there. `:strand-netty:pmdMain`, `checkPolicyExceptions`, and Spotless passed. Netty main PMD findings fell from 499 to 496; the refreshed 21-report inventory has 4,629 findings.

Grouped 11 related assertion pairs in `AckWaitsTest` with JUnit `assertAll` and named checks. The focused conformance test, `:strand-conformance:pmdTest`, and Spotless passed; conformance PMD fell from 813 to 802 and the 21-report inventory has 4,618 findings.

### Shutdown boundary test ordering — 2026-12-01

The full integration run exposed a race in `CompletionBoundaryTest`: it awaited `shutdownResult()` but immediately inspected the separate `shutdown()` stage. `OwnerShutdown` publishes the result before dispatching completion of that stage, while `resourcesTerminated()` marks a later cleanup boundary. The test now awaits `shutdown().isDone()` before checking that deadline shutdown completed exceptionally. The focused class and full `:strand-integration-test:test` suite passed; production shutdown behavior did not change.

Grouped five multi-assert checks in `EndpointTest` with JUnit `assertAll`; the focused test, PMD, and Spotless passed. Core test PMD fell from 525 to 520; the 21-report inventory now has 4,611 findings.

Grouped two more independent `EndpointTest` checks with `assertAll`; the focused class, PMD, and Spotless passed. Core test PMD fell from 520 to 518; total inventory now has 4,611 findings.

Replaced all 24 PMD `AvoidLiteralsInIfCondition` findings with protocol and timing constants. Core, conformance, integration-test, load, and Netty tests passed; affected PMD reports and Spotless passed. The full report inventory confirms zero findings for that rule and 220 `LongVariable` findings. Total PMD findings fell from 4,611 to 4,587.

Moved all 24 `AssignmentInOperand` expressions into separate statements without changing loop bounds, read order, or sequence values. Core, conformance, integration-test, load, and Netty test suites passed with the affected PMD reports and Spotless. The refreshed 21-report inventory has zero `AssignmentInOperand` and 4,560 findings.

Split the ACK deadline boundary into separate before-deadline and after-deadline tests, and grouped the close stream-state assertions. `EndpointTest`, core PMD, and Spotless passed; core test PMD fell from 514 to 512 and the inventory now has 4,558 findings.

Separated the received-close checkpoint from the later connection-error case. The focused `EndpointTest`, core PMD, and Spotless passed; core test PMD fell from 512 to 511 and the inventory now has 4,557 findings.


Changed `OwnRequestLedgerTest` reference-model storage from `TreeMap` to ticket-indexed `ArrayList` with a non-null sentinel. All 400 seeded random event sequences passed, and `UseConcurrentHashMap` is now zero in core tests. Grouped the assertions in `NioStrandReservationTest.aFirstRequestSentRightAfterConnectingIsHeldUntilTheHandlerFactoryFinishes`; its focused test, PMD, and Spotless passed, reducing NIO test PMD to 448.


Grouped independent status and resource assertions in three more `NioStrandReservationTest` cases. All three focused cases, NIO test PMD, and Spotless passed; NIO test PMD now reports 445 findings.


Grouped independent status and reservation assertions in four additional NIO limit tests. All four focused cases, `:strand-nio:pmdTest`, and Spotless passed. NIO test PMD now reports 441 findings.


Grouped assertions in two NIO response-budget tests. Both focused cases, NIO test PMD, and Spotless passed. NIO test PMD now reports 439 findings.


Grouped assertions in three NIO deadline, resolver, and listener-close tests. Focused tests, NIO test PMD, and Spotless passed. NIO test PMD now reports 436 findings.


Grouped exception and observation-quota assertions in two NIO tests. Both focused tests, NIO test PMD, and Spotless passed. NIO test PMD now reports 434 findings.


Grouped the invalid-status and observation-limit assertions in two more NIO tests. Both focused tests, NIO test PMD, and Spotless passed. NIO test PMD now reports 434 findings.


Used an explicit queue timeout failure and grouped the two remaining assertions in the peer-cancellation NIO test. The focused test, NIO test PMD, and Spotless passed; NIO test PMD now reports 433 findings.


Grouped assertions in the slow-observer and rejected-app-executor NIO tests. Both focused cases, NIO test PMD, and Spotless passed. NIO test PMD now reports 431 findings.

Grouped assertions in six `NioStrandReservationTest` cases. All six focused tests, `:strand-nio:pmdTest`, and Spotless passed; NIO test PMD fell to 425 and the 21-report inventory now has 4,161 findings.

Grouped the assertions in all 18 flagged `RequestOutcomeTest` cases with AssertJ `SoftAssertions`. The class tests, `:strand-nio:pmdTest`, and Spotless passed; NIO test PMD fell to 407 and the inventory now has 4,143 findings.

Grouped the assertions in all 19 flagged `NettyRequestOutcomeTest` cases with AssertJ `SoftAssertions`. The class tests, `:strand-netty:pmdTest`, and Spotless passed; Netty test PMD fell to 1,061 and the inventory now has 4,124 findings.

Grouped the remaining `NettyStrandReservationTest` assertions with AssertJ's `assertSoftly` callback, avoiding a new coupling finding. Moved the huge-deadline boundary case into `NettyStrandUsageTest`. Both focused classes, `:strand-netty:pmdTest`, Spotless, and the `AtLeastOneConstructor` TestKit regression passed. Netty test PMD now reports 1,038 findings; the 21-report inventory has 4,101 findings and zero analysis errors. The reservation test has no `UnitTestContainsTooManyAsserts`, `CouplingBetweenObjects`, or `LongVariable` findings. The constructor rule remains active in main and excluded only from `test` and `testFixtures`.

Disabled `AtLeastOneConstructor` in the shared PMD ruleset. Ten findings would require empty constructors that trigger `UnnecessaryConstructor`; the six stateful findings would move field initialization into constructors against the selected Error Prone `InitializeInline` policy. The TestKit case confirms that `UnnecessaryConstructor` and other PMD checks remain active across main, test, and testFixtures. Removed the now-redundant test-only ruleset, refreshed all 21 PMD reports, and regenerated the current TSV. The full `verifyPmdReports` run passed with zero missing reports and configuration errors. Current PMD inventory at this point was 3,833 warnings, including 3 API and 10 JMH findings; `AtLeastOneConstructor` was zero.

Removed the now-obsolete PMD constructor-warning suppressions and their policy entries from all 10 JMH benchmark classes. Kept the SpotBugs setup suppressions. `:strand-benchmark:pmdJmh`, `:strand-benchmark:verifyPmdReports`, and `:strand-benchmark:spotlessJavaCheck` pass; JMH PMD is zero. The refreshed inventory has 3,823 warnings, 3 API findings, and zero `AtLeastOneConstructor` findings.

Removed the remaining `AtLeastOneConstructor` suppressions and policy entries from API and NIO main sources. `:strand-api:verifyPmdReports`, `:strand-nio:verifyPmdReports`, `:strand-nio:spotlessJavaCheck`, and `checkPolicyExceptions` pass. API PMD is zero; NIO main fell from 155 to 152. The complete current TSV has 3,817 warnings, zero constructor-rule findings, and zero report configuration errors.

### 2026-12-01 Netty assertion cleanup

Cleared all 192 `UnitTestContainsTooManyAsserts` findings from the Netty test report. Reworked tests to collect related AssertJ checks while retaining their existing cases; converted asynchronous callback checks to capture values and assert on the test thread. Targeted Netty tests, formatting checks, and `verifyPmdReports` passed. The refreshed Netty reports contain 487 main and 772 test findings; repository total is 3,564.

### 2026-12-02 unused suppression cleanup

Removed 158 ineffective PMD suppression annotations from 37 Java files and 148 policy exceptions they had made stale. API PMD and load PMD are now zero; `UnnecessaryWarningSuppression` is zero repository-wide. The refreshed PMD report inventory has 998 findings across 21 reports. `checkPolicyExceptions`, `verifyPmdReports`, and `spotlessCheck` passed; Error Prone and SpotBugs inventories remain 0 and 546 respectively from their latest complete runs. Remaining #512 warnings still block forced enforcement.

### 2026-12-02 PMD name cleanup

Renamed colliding private fields and the test-only step-name constant, then renamed one short local to `identifier`. Conformance, core, integration, and Netty tests passed; affected PMD and Spotless checks passed. PMD is now 993 findings across 21 reports; `AvoidFieldNameMatchingMethodName` and `ShortVariable` are zero. The current PMD TSV was refreshed from every report.

### 2026-12-02 full SpotBugs refresh

Forced every SpotBugs source-set task and report verifier available in the main build. All 17 nonempty module source sets have zero findings, analysis errors, and missing classes. Existing build-logic and consumer reports also show zero, but were not regenerated in this pass; `deployTest` remains the final freshness gate. Replaced the stale SpotBugs TSV with the empty finding ledger. The previously recorded 546 findings were stale after intervening cleanup.

### 2026-12-02 intentional empty callbacks

Kept 20 framework and observer callbacks empty and recorded method-scoped `UncommentedEmptyMethodBody` policy exceptions. This preserves no-op semantics without adding comments forbidden by the package-private policy. Full Netty and integration-test suites passed, as did Netty/integration PMD, Spotless, and `checkPolicyExceptions`. The rule is now zero in all refreshed reports; current PMD locations were regenerated.


### 2026-12-02 integration assertion cleanup

Grouped related checks in TCP close-race, transport-failure, TLS-boundary, core TCP/TLS delivery, Netty socket-write, and withdrawal-race tests. Preserved early socket-write failure and the existing allowance for multiple withdrawal events. Reworked the withdrawal helper to report invalid outcomes for one final grouped assertion. Added two method-scoped `PMD.CloseResource` exceptions because each test borrows its channel EventLoop and shuts down the owning group in `finally`. Focused integration tests, integration PMD, `checkPolicyExceptions`, and Spotless passed. Refreshed PMD inventory: 928 findings across 21 reports.


### 2026-12-02 integration status-test cleanup

Grouped the final checks in `CompletionBoundaryTest`, the idle-ping failure test, and the one-byte transport-reassembly test. Reused the existing bounded `awaitTrue` helper for handler entry. The focused tests, integration PMD, and Spotless passed. Refreshed PMD inventory: 924 findings across 21 reports.


### 2026-12-02 Netty boundary and credential-close assertions

Grouped the related checks in five outbound-buffer boundary tests and six credential-close tests. Kept the backpressure precondition before the blocking socket read, retained shutdown and buffer-release checks, and preserved each connection notice before follow-up actions. The focused suites, integration PMD, and Spotless passed. Refreshed PMD inventory: 913 findings across 21 reports.


### 2026-12-02 executor-stall assertions

Captured the result and observation states before grouping checks in the two executor-stall tests. Kept identity checks with AssertJ `isSameAs` and left cancellation, abort, and executor-release order intact. The focused test suite, integration PMD, and Spotless passed. Refreshed PMD inventory: 911 findings across 21 reports.


### 2026-12-02 resource-release assertions

Grouped socket-close, owner-shutdown, and TLS accounting checks in `ResourceReleaseTest`. Captured resource results after their original completion boundaries; shutdown-thread and event-loop waits remain in place. Focused tests, integration PMD, and Spotless passed. The compile exposed an Error Prone `NegativeBoolean` warning, fixed by renaming the captured result to `socketsClear`; the rerun emitted no new checker warning. Refreshed PMD inventory: 909 findings across 21 reports.


### 2026-12-02 TLS saturation assertions

Kept saturation and pending-request guard failures before cancellation can change their state. Grouped response identity, cancellation outcome, observed certainty, and high-water limit checks after relay cleanup; resource high-water values remain observable after usage returns to zero. Baseline and updated focused tests, integration PMD, and Spotless passed. Refreshed PMD inventory: 908 findings across 21 reports.

### 2026-12-02 saturation cross-flow naming cleanup

Renamed four locals flagged by PMD in `SaturationCrossFlowTest`; test behavior is unchanged. The focused saturation tests, integration PMD, and Spotless passed. Refreshed all 21 PMD reports and the ledger: 905 findings remain. Error Prone and SpotBugs ledgers are unchanged.

### 2026-12-02 preparation overlap test split
Split preparation saturation/cancellation from shutdown deadline and prepared-resource claim into separate parameterized tests. Kept the wait guards, cancellation error type, resource accounting, disposal count, and shutdown-result identity checks. Both focused suites, integration PMD, and Spotless passed; the new helper adds no Error Prone diagnostics. `UnitTestContainsTooManyAsserts` is now zero across 21 current PMD reports. Refreshed the PMD ledger: 894 findings remain.


### 2026-12-02 refreshed PMD inventory

Split `PreparationOverlapTest` into focused preparation-cancellation and post-shutdown resource-claim tests. Both focused suites passed. `CoreWithdrawalRaceTest` now uses a short frame-count constant and explicit TLS version selection; its focused tests, PMD, and Spotless passed. Integration-test PMD is now 99 findings.

Forced a fresh PMD run across all 21 reports with `./gradlew pmdMain pmdTest pmdTestFixtures pmdJmh --console=plain --no-parallel --rerun-tasks --no-build-cache`. The build passed with zero XML parse errors. Current inventory is 888 findings: conformance test 115; core main/test/testFixtures 64/63/2; integration test 99; Netty main/test 232/176; NIO main/testFixtures 108/29. All other reports are zero. Largest rule groups are `AvoidCatchingGenericException` 116, `TooManyMethods` 112, `OnlyOneReturn` 108, `LoosePackageCoupling` 103, and `AvoidInstantiatingObjectsInLoops` 65. Exact locations are in [the refreshed PMD TSV](issue-512-pmd-current.tsv).


The remaining `LongVariable` finding was `pendingNotResponse` in `ResourceReleaseTest`. Replaced the temporary boolean with a guarded certainty assertion, avoiding a new Error Prone `NegativeBoolean` warning. The focused test, PMD, Error Prone compilation, and Spotless passed. Integration-test PMD is now 98; refreshed reports contain 887 PMD findings in total, with exact locations in [the current PMD TSV](issue-512-pmd-current.tsv).


Removed the two `OnlyOneReturn` findings in `EndpointTest` exception-probe helpers by recording the caught outcome and returning once. The complete `EndpointTest` suite, PMD, Error Prone compilation, policy-exception check, and Spotless passed. Core test PMD fell from 63 to 61; current reports contain 885 findings across 21 reports, with locations in [the current PMD TSV](issue-512-pmd-current.tsv).


Cleared the three remaining core-test `OnlyOneReturn` findings in `splitPoints`, `sentClose`, and `Golden.lines` without changing their generated split points, close detection, or golden-file update/read paths. The full core suite, PMD, Error Prone compilation, policy-exception check, and Spotless passed. Core test PMD is 58; current reports contain 882 findings across 21 reports. [The PMD TSV](issue-512-pmd-current.tsv) contains the refreshed exact locations.


Extracted the identical required-field scan from Netty and NIO `CommonSettings.validate()` into `missingSettings()`. Both builder test classes, PMD, Error Prone compilation, policy-exception check, and Spotless passed. `NPathComplexity` is now zero in both `validate()` methods. Fresh Netty/NIO main reports have 231/106 findings; current PMD inventory is 879 across all 21 reports. Exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).


Split NIO vector preflight checks into setup, request, and cancel validation helpers while preserving diagnostic order and text. The full conformance suite, PMD, Error Prone compilation, policy-exception check, and Spotless passed. Conformance test PMD fell from 115 to 112. Current PMD inventory is 876 across 21 reports; exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).


Replaced repeated negative-sentinel ternaries in `AppFixture.Spec.build()` with one `defaultTo` helper. The full Netty suite, PMD, Error Prone compilation, policy-exception check, and Spotless passed. Netty test PMD fell from 176 to 175, and `NPathComplexity` is zero in this fixture. The NIO preflight refactor also cleared its request-helper NPath warning. Current PMD inventory is 873 across 21 reports; exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).


Moved vector cross-validation out of `VectorSchema` into `VectorCrossCheck`, keeping check order, error paths, and diagnostic text. The full conformance suite, PMD, Error Prone compilation, policy-exception check, and Spotless passed. Conformance test PMD fell from 110 to 107; the `VectorSchema.crossCheck` complexity findings cleared. Current PMD inventory is 870 across 21 reports; exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).


### 2026-12-02 integration disconnect-scenario extraction

Split the multi-client abrupt-disconnect test into scenario phases while preserving all 16-client response, close-notice, request-count, and event-log assertions. The focused test, integration PMD, policy-exception check, and Spotless passed. The method's cognitive, cyclomatic, and NPath findings cleared without adding helper-class warnings. Integration-test PMD is now 95; the refreshed ledger contains 867 findings across 21 reports. Exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).


### 2026-12-02 integration single-return cleanup

Changed `Transport.wire()` to assign by enum branch and return once. Changed `ResourceProbe.hasScheduledTasks()` to record the first match and return once. The full integration-test suite, PMD, policy-exception check, and Spotless passed. Integration-test PMD is now 93; the refreshed ledger contains 865 findings across 21 reports. Exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).


### 2026-12-02 integration OnlyOneReturn cleanup

Removed the nine remaining integration-test `OnlyOneReturn` findings in `ProgressChannel`, the output drivers, and `TlsProbe`. Extracted socket-write phases to helpers and kept zero-write retry, byte-progress, and buffer-release behavior. The full integration-test suite, PMD, policy-exception check, and Spotless passed. Integration-test PMD is now 82; the refreshed ledger contains 854 findings across 21 reports. Exact locations are in [the current PMD TSV](issue-512-pmd-current.tsv).

### 2026-12-02 collection interface cleanup

Declared collection fields and locals by the interfaces their callers use while retaining the existing implementations, ordering, and concurrency behavior. The integration, conformance, core, and NIO test suites, focused PMD reports, policy-exception check, and Spotless passed. Integration-test PMD fell from 82 to 78, conformance test from 107 to 105, core main from 64 to 63, and NIO test fixtures from 29 to 28. The latest available reports contain 846 findings; other source-set reports have not been freshly rerun after these changes. The existing JSpecify metadata and PMD auxiliary-classpath warnings remain.

Declared eight Netty queue fields by the `Queue` interface while retaining their `ArrayDeque` implementations and operation order. The full Netty and integration-test suites, Netty main PMD, policy-exception check, and Spotless passed. Netty main PMD fell from 231 to 223; the latest available reports contain 838 findings. A separate `IdentityHashMap` declaration remains concrete: declaring it as `Map` produced the Error Prone `IdentityHashMapUsage` warning, so that attempted change was reverted. The remaining reports still require a fresh complete run.

Replaced the Throwable cycle detectors in Netty and NIO with sets backed by `IdentityHashMap`. Identity-based membership and cause traversal order remain the same. This clears the Netty `LooseCoupling` warning without triggering Error Prone `IdentityHashMapUsage`, and removes the corresponding NIO policy exception. Both handler-failure log tests, main PMD reports, policy-exception check, and Spotless passed. Netty main PMD is 222, NIO main remains 106, and the latest available reports contain 837 findings. Other source-set reports still require a fresh complete run.

Changed the WebSocket test helpers' switch statements to assign each existing result before a single return. The full Netty test suite, test PMD, policy-exception check, and Spotless passed. Netty test PMD fell from 175 to 166; the latest available reports contain 828 findings. Other source-set reports still require a fresh complete run.

Refactored `ControlledPassage` write and blocked-write wait paths to return once while preserving lock ownership, deferred writes, write limits, and the timeout result. The full NIO, conformance, and integration suites passed before extracting the limited-write helper. After extraction, the full conformance suite, `CloseRaceIntegrationTest`, fixture PMD, policy-exception check, and Spotless passed. NIO fixture PMD fell from 28 to 24 without adding a nesting warning. The latest available reports contain 824 findings; other source sets still require a fresh complete run.

Changed the partial-write observation and passage-contract loops to return once, preserving the matching-frame and first-blocked-write exit points. Passage contract tests, the full conformance suite, fixture PMD, policy-exception check, and Spotless passed. NIO fixture PMD fell from 24 to 22. Renamed four private conformance helper types to describe their roles; the full conformance suite, test PMD, policy-exception check, and Spotless passed. Conformance PMD fell from 105 to 101. The latest available reports contain 818 findings; other source sets still require a fresh complete run.

Renamed the integration transport interface, its connection and request adapters, and the sent-request helper to describe their roles. The full integration suite, test PMD, policy-exception check, and Spotless passed. Integration PMD fell from 78 to 71; the latest available reports contain 811 findings. Other source sets still require a fresh complete run.

Separated buffered frame extraction from input setup and moved elapsed-time updates into the corresponding ACK-wait value. Existing partial-frame, preface, malformed-length, binary-message, and ACK deadline checks passed as part of the full conformance suite. Test PMD, policy-exception check, and Spotless passed; conformance PMD fell from 101 to 97. The latest available reports contain 807 findings. Other source sets still require a fresh complete run.

Simplified outcome-status aggregation and consolidated the duplicate orphan-anchor reporting in `RequirementIndex`. The full conformance suite, test PMD, policy-exception check, and Spotless passed. Conformance PMD fell from 97 to 95; the latest available reports contain 805 findings. Other source sets still require a fresh complete run.

Separated sent-frame description and per-vector server authentication-gate checks in `AuthVectorsTest`. The tests retain their ordering, minimum observed counts, and soft assertions. The full conformance suite, test PMD, policy-exception check, and Spotless passed. Conformance PMD fell from 95 to 92; the latest available reports contain 802 findings. Other source sets still require a fresh complete run.

Separated per-vector close checks and extracted the per-step unsupported-feature scan. The close tests retain their frame ordering, exception cases, soft assertions, and minimum observed counts; the runner retains diagnostic order and deduplication. The full conformance suite, test PMD, policy-exception check, and Spotless passed. Conformance PMD fell from 92 to 88; the latest available reports contain 798 findings. Other source sets still require a fresh complete run.

Extracted the expected close-code selection from the per-vector assertion, retaining its evaluation before the error-code assertion. The full conformance suite, test PMD, policy-exception check, and Spotless passed. Conformance PMD is 87; the latest available reports contain 797 findings. Other source sets still require a fresh complete run.

Separated example frame, result, and close checks into per-step operations, and separated timeout-vector validation from the count of declared vectors. The assertions, diagnostics, and minimum counts remain in place. The full conformance suite, test PMD, policy-exception check, and Spotless passed. Conformance PMD fell from 87 to 84, with no remaining `CognitiveComplexity` findings in that report. The latest available reports contain 794 findings; other source sets still require a fresh complete run.

Separated JSON object and array reading, server-auth and stream-number validation, request write-limit checks, shape checks, and hexadecimal digit checks into focused methods. The validation order, duplicate-key detection, and error messages remain unchanged. The full conformance suite, test PMD, policy-exception check, and Spotless passed. Conformance PMD fell from 84 to 79; the latest available reports contain 789 findings. Other source sets still require a fresh complete run.

### 2026-12-02 short class name cleanup

Renamed the 20 remaining `ShortClassName` types to role names of at least five characters. Integration types are now `AppTypes`, `AppTypes.Connection`, `AppTypes.Inbound`, `AppTypes.Listener`, `LimitSpec`, `AppRig`, and `WirePeer`. Core types are `Outbox.QueueNode`, `UnitSlicer.SliceSink`, `LivenessTimers.PendingWait`, and the stream-split test's `SplitCase`. Netty and NIO types are `EngineLoop`, `ConnectionParams.TlsSettings`, `TlsEngines.AlpnHooks`, `TlsPipe.WriteSink`, `AppFixture.LimitSpec`, `TlsPipeTest.CapturedWire`, and `InMemoryPassage.PassagePair`. The test CloseResource allowlist now names `WirePeer#passage()`. Qualified `@Nullable` type uses were updated with the class names. Behavior is unchanged.

Core, Netty, NIO, and integration-test suites passed, along with their refreshed PMD reports, `checkPolicyExceptions`, and Spotless. Those reports have zero processing errors and zero `ShortClassName` findings. Counts are core 119 (main 60, test 57, testFixtures 2), integration test 57, Netty 382 (main 218, test 164), and NIO 125 (main 104, test 0, testFixtures 21). Conformance remains 79 from its latest report. The ledger contains 762 findings. The full `deployTest` gate, forced failure switch, review, and PR/CI confirmation remain outstanding.
