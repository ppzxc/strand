# Issue #512: initial diagnostic capture

Captured 2026-11-28 (Asia/Seoul) from the first full collection. TSVs preserve each diagnostic location and rule; raw generated XML/log files are not committed.

| Tool | Collection commit | Reports/logs | Findings | Rules/checkers |
|---|---|---:|---:|---:|
| PMD | `436e31bb7a207a3fa76931be78eb6d62a1f19262` | 19 managed + 2 consumers | 34,715 managed + 78 consumer | 110 |
| SpotBugs | `95385f6b43199c587671341fb8127b4de37535d6` | 19 XML | 549 | 37 |
| Error Prone | `c1acb37caaae49b75eacddf9bfedc252f9c5c909` | 19 source-set logs | 3726 | 63 |

Integrated collection head: `c849768c8c9059083d74714f6089ce45f5ae7021`. The root `./gradlew check --console=plain --no-parallel --rerun-tasks --no-build-cache` passed there: diagnostic findings were collected as warnings, and analysis/report generation had no failures or missing managed reports.

## Fresh acceptance rerun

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
| Dependency verification allowlist | Permit `spotbugs-annotations:4.10.5` and its `jsr305:3.0.2` metadata only on the compile classpaths of `strand-netty` and `strand-nio`. | Exact paired `@SuppressFBWarnings` / `@PolicyException` declarations need the annotation types at compile time; both remain absent from runtime and publication metadata. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `DMI_RANDOM_USED_ONLY_ONCE` | `EndpointOutboxOrderTest.scenario(long)` only. | This seeded generator is consumed repeatedly by a committed golden model; changing the draw sequence changes the golden trace digests. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `DMI_RANDOM_USED_ONLY_ONCE` | `EndpointTicketOrderTest.scenario(long)` only. | This seeded generator is consumed repeatedly by a committed golden model; changing the draw sequence changes the golden trace digests. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `EI_EXPOSE_REP2` | `ControlledPassage(Passage)` in NIO test fixtures only. | The wrapper must retain the exact active passage it delegates to; copying a transport resource would change its identity and behavior. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `EI_EXPOSE_REP` | `InMemoryPassage.Pair.first()` only. | Tests must operate on the first mutable endpoint of the connected in-memory pair. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `EI_EXPOSE_REP` | `InMemoryPassage.Pair.second()` only. | Tests must operate on the second mutable endpoint of the connected in-memory pair. | ppzxc (#512) | 2027-02-23 |
| SpotBugs `SF_SWITCH_FALLTHROUGH` | `TlsOutputDriver.handshakeClient` and `TlsProbe.drive` only. | SpotBugs 4.10.5 reports fall-through although every handshake status branch ends with `break` and the default throws; the source control flow has no fall-through. | ppzxc (#512) | 2027-02-23 |
| PMD `AtLeastOneConstructor` | The 10 public JMH benchmark classes: `DeadlineExpiryBenchmark`, `OutboxBenchmark`, `ReceiveBigFrameBenchmark`, `ReceiveManySmallFramesBenchmark`, `ReceivePingBenchmark`, `ReceiveRequestFramesBenchmark`, `RespondBenchmark`, `ResponseConsumeBenchmark`, `TicketLookupBenchmark`, and `WriteCompletionBenchmark`. | JMH uses each valid implicit public no-arg constructor; adding explicit empty constructors triggers `UncommentedEmptyConstructor` and provides no behavior. | ppzxc (#512) | 2027-02-23 |
| PMD `TooManyMethods` | `BenchSupport` only. | Its package-private helpers share the benchmark endpoint/frame setup boundary; splitting them adds indirection without reducing complexity. | ppzxc (#512) | 2027-02-23 |
| PMD `LocalVariableDeclarationShouldBeAtStartOfBlock` | `TicketLookupBenchmark.prepare`, `prepareEndpoint`, `verifyState`, and `cancelAndRecharge` only. | Inline final locals satisfy `InitializeInline`; exact method scopes keep the PMD rule enabled elsewhere. | ppzxc (#512) | 2027-02-23 |
| Error Prone `InitializeInline` | `BenchSupport.establish`, `receive`, `drainMessages`, `receivedStreamIds`, `establishWithPendingRequests`; `DeadlineExpiryBenchmark.Background.build`, `Background.requireNoEvents`, `ForExpire.expireRequests`; `OutboxBenchmark.prepare`; `ReceiveBigFrameBenchmark.setup`; `ReceiveManySmallFramesBenchmark.setup`; `ReceivePingBenchmark.prepare`; `ReceiveRequestFramesBenchmark.prepareFrames`; `ResponseConsumeBenchmark.prepare`; `TicketLookupBenchmark.prepareEndpoint`, `verifyState`, `expectedState`; `WriteCompletionBenchmark.prepare`, `writeBatchAndCancel`. | PMD requires block-leading declarations before later branch/setup assignments; inline initialization would conflict with the enforced PMD layout or duplicate endpoint/setup work. The rule stays enabled for every other method. | ppzxc (#512) | 2027-02-23 |
| PMD `AvoidDuplicateLiterals` | Skip string literals inside annotations; retain the rule for Java code. | Repeated `@SuppressFBWarnings` and `@PolicyException` metadata must match exactly. A regression test confirms repeated code literals still report. | ppzxc (#512) | 2027-02-23 |

PMD `CommentRequired` remains enabled for public/protected methods only. The PMD rule cannot express visibility-limited requirements for classes, fields, and enums; those are handled by the existing `PublicApiJavadocRule` for published sources. Package-private methods are left ignored by PMD. The existing custom comment rule still rejects package-private Javadocs and ordinary comments.

## Remediation in this branch

- Kept both PMD final rules enabled. The Error Prone `UnnecessaryFinal` and `Var` advice is disabled because both reject explicit final modifiers; their initial counts remain in the captured TSVs.
- Excluded PMD `CommentDefaultAccessModifier`; the custom `AllowedJavaCommentsRule` remains enabled. A focused test verifies package-private Javadocs still fail.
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
- Cleared the remaining JMH PMD diagnostics while keeping both final rules enabled. The only rule exceptions are the 10 implicit JMH constructors, cohesive `BenchSupport`, and exact `TicketLookupBenchmark` methods listed above. Method-level `InitializeInline` exceptions are limited to declaration-first setup and branch-assignment methods; no checker was disabled globally.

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

The first capture reported P2 `EI_EXPOSE_REP` on both public `PreparationFailure.cause()` methods (`PreparationFailure.java:26`). Existing API tests require the cause to be the original throwable instance (`isSameAs(boom)`) and callers inspect concrete failure types; wrapping or copying it would change the contract and lose subtype identity. Both accessors use method-scoped Java `@SuppressWarnings("EI_EXPOSE_REP")` paired with the exact `@PolicyException` approval. `gradle/spotbugs-exclude-filter.xml` excludes only that rule on those two exact methods; its TestKit regression confirms the matching accessor is filtered and an unfiltered control finding remains. This avoids emitting the CLASS-retained SpotBugs annotation into consumer-facing API classfiles. Each policy record has `approvedBy = "ppzxc (#512)"` and `reviewBy = "2027-02-23"`; no class-wide suppression was added.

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

The remaining P2 reports were intentional mutable-resource sharing: the `ControlledPassage` constructor must retain the exact live transport, and `InMemoryPassage.Pair.first()` / `second()` must return the connected mutable endpoints to test callers. Each has a declaration-scoped source-retained `@SuppressWarnings` paired with a same-rule `@PolicyException` and an exact entry in `gradle/spotbugs-exclude-filter.xml`. This avoids a SpotBugs annotation reference in fixture class files; the filter controls remain in `SpotBugsCheckTest`.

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
