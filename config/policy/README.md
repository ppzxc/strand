# 정적 분석 예외 정책

이 문서는 Strand의 정적 분석 예외를 사람이 검토하기 위한 상시 정책 문서다. 개별 예외를 모두 옮겨 적는 수기 원장이 아니라, 예외 규모의 기준선과 전역 제외를 설명하고 기계 판독 가능한 정본으로 안내한다.

## 정본과 문서 범위

- 개별 승인의 **사유·승인자·`reviewBy`의 정본은 같은 디렉터리의 [`policy-exceptions.xml`](policy-exceptions.xml)이다.** 이 문서의 수치나 설명이 XML과 다르면 XML을 기준으로 이 문서를 고친다.
- 이 문서는 642개 레코드를 다시 나열하지 않는다. 개별 위치·멤버·규칙·승인 내역은 XML과 실제 억제 설정에서 확인한다.
- 카테고리·소유자·개선 상태를 위한 XML 속성이나 레코드 종류를 새로 만들지 않는다. 이 문서는 XML 레지스트리를 대체하지 않는다.
- #556은 기준선과 문서 골격을 고정한다. 사유 기반 분류와 카테고리별 재검토 운영 규칙은 #557·#558에서 확장한다.

## 기준선

| 항목 | 값 |
| --- | --- |
| 기준 커밋 | [`f080272f82835c709f33b299559861bc895ca49b`](https://github.com/ppzxc/strand/commit/f080272f82835c709f33b299559861bc895ca49b) |
| 기준 상태 | #555가 병합된 `main` |
| 집계일 | 2026-12-14 (UTC) |
| 집계 대상 | `config/policy/policy-exceptions.xml` |
| 총계 | **642개** |

집계는 XML 파서로 세 요소 종류를 센 뒤 각 설정 파일의 실제 항목과 교차 확인했다. 루트 요소의 전체 자식 요소 수도 642개로 같고, 세 종류의 합은 `624 + 15 + 3 = 642`다.

### 레코드 종류별 수치

| 레코드 종류 | XML 요소 | 건수 | 적용 대상과 의미 |
| --- | --- | ---: | --- |
| 일반 항목 | `<entry>` | 624 | Java `@SuppressWarnings`·`@SuppressFBWarnings`, Kotlin `@Suppress` 등 소스 코드의 개별 억제 승인 |
| SpotBugs 전용 항목 | `<spotbugs>` | 15 | [`config/spotbugs/exclude-filter.xml`](../spotbugs/exclude-filter.xml)의 `<Match>` 15개와 대응하는 저장소 필터 승인 |
| PMD XPath 항목 | `<pmdXPath>` | 3 | [`config/pmd/pmd-java.xml`](../pmd/pmd-java.xml)의 `violationSuppressXPath` 3개와 대응하는 특정 AST 범위 승인 |
| **합계** | | **642** | |

일반 항목 624개에는 PMD뿐 아니라 Error Prone과 컴파일러 관련 억제도 있으므로, 624개를 PMD 예외로 부르지 않는다. SpotBugs 전용 15개와 PMD XPath 3개를 일반 항목에 더하면 전체 642개가 되며, 전역 제외는 여기에 포함하지 않는다.

642개 레코드 모두 사유·승인자·`reviewBy`를 갖는다. `reviewBy` 범위는 2027-03-31부터 2027-10-31까지이고, 가장 이른 만료일은 2027-03-31이다(71건).

## 전역 제외

전역 제외는 특정 파일·타입·멤버를 승인하는 대신 규칙, 진단 범주 또는 분석 경로 전체를 끄는 설정이다. **전역 제외는 642개의 개별 승인 레코드와 합산하거나 이중 집계하지 않는다.** 반대로 전역 제외로 사라진 경고를 개별 예외가 제거된 실적으로 세지 않는다.

### PMD 전역 규칙 제외

`config/pmd/`의 규칙 세트에서 다음 규칙을 전역으로 제외한다. 테스트·JMH 규칙은 기본 규칙을 상속하므로, 아래 추가 제외는 해당 소스 세트에만 적용된다.

| 설정 파일 | 적용 범위 | 제외 규칙 |
| --- | --- | --- |
| `pmd-java.xml` | 모든 소스 세트가 상속하는 기본값 | `CommentDefaultAccessModifier`, `LocalVariableDeclarationShouldBeAtStartOfBlock`, `CommentRequired`, `CommentContent`, `DoNotUseThreads` |
| `pmd-java-test.xml` | `test`, `testFixtures` | 기본 제외에 더해 `AtLeastOneConstructor`, `AvoidDuplicateLiterals`, `UnitTestContainsTooManyAsserts`, `UseConcurrentHashMap` |
| `pmd-java-jmh.xml` | `jmh` | 기본 제외에 더해 `AtLeastOneConstructor` |

`DoNotUseThreads`의 설명에는 Strand가 J2EE 웹 애플리케이션이 아닌 독립 라이브러리라는 사유와 2027-10-31 재검토일이 규칙 세트에 직접 적혀 있다. `CommentRequired`·`CommentContent` 제외는 저장소의 Java 주석·Javadoc 금지 정책과 충돌하지 않게 하는 설정이다. 테스트 규칙의 제외 사유는 `pmd-java-test.xml`의 설명에, JMH의 `AtLeastOneConstructor` 제외 사유는 `pmd-java-jmh.xml`의 설명에 있다.

다음 네 규칙은 카테고리에서 제외한 뒤 별도 설정으로 다시 활성화했으므로 **전역 제외가 아니다**.

| 규칙 | 재설정 내용 |
| --- | --- |
| `OnlyOneReturn` | `allowGuardIfs=true`로 다시 활성화 |
| `LawOfDemeter` | 별도 규칙으로 다시 활성화하고 `HandlerFailureLogSupport`의 XPath 승인 1건을 둠 |
| `LoosePackageCoupling` | `io.github.ppzxc.strand.nio.internal`, `io.github.ppzxc.strand.netty.internal`을 대상으로 다시 활성화 |
| `AvoidDuplicateLiterals` | `skipAnnotations=true`로 다시 활성화. 단, `pmd-java-test.xml`에서는 테스트용으로 다시 전역 제외 |

따라서 `pmd-java.xml`의 `violationSuppressXPath` 3개는 위 PMD XPath 항목 3개로서 642개에 포함되며, 전역 제외와 별개다.

### Error Prone 전역 제외

[`config/errorprone/checks.cfg`](../errorprone/checks.cfg)에서 다음 여섯 검사를 `:OFF`로 끈다.

| 검사 | 설정에 기록된 사유 |
| --- | --- |
| `UnnecessaryFinal` | PMD가 요구하는 `final`과 충돌 |
| `Var` | PMD가 요구하는 `final`과 충돌 |
| `Varifier` | Java 8 및 PMD `UseExplicitTypes`와 충돌하는 `var` 제안 |
| `TraditionalJavadocToMarkdown` | Java 8에서 Markdown Javadoc 문법을 쓸 수 없음 |
| `BooleanParameter` | 제안하는 인라인 주석이 저장소 주석 금지 정책과 충돌 |
| `MissingJavadoc` | 모든 Javadoc과 주석을 금지하는 저장소 정책과 충돌 |

`Varifier`·`TraditionalJavadocToMarkdown`·`BooleanParameter`의 설정 주석에는 승인 `ppzxc (#512)`와 재검토일 2027-02-23이 적혀 있다. 이 날짜는 XML 레지스트리의 `reviewBy`가 아니라 전역 Error Prone 설정의 재검토일이다.

그 밖에 Error Prone에는 다음 전역 범위 설정이 있다.

- `-XepExcludedPaths`는 `generated`, `generated-sources`, `vendor`, `third-party`, `third_party` 경로를, `-XepDisableWarningsInGeneratedCode`는 생성 코드의 경고를 제외한다.
- 배포하지 않는 부하 하네스 `strand-load`에는 [`strand.load-conventions.gradle.kts`](../../build-logic/src/main/kotlin/strand.load-conventions.gradle.kts)가 `-Xep:Java8ApiChecker:OFF`를 추가한다. 이 모듈은 Java 8 산출물이 아니라 toolchain 버전으로 컴파일하기 때문이다.
- 라이브러리 모듈의 `compileTestJava`에서는 NullAway를 끈다. main 패키지의 `@NullMarked`가 같은 이름의 테스트 패키지로 번지는 것을 막기 위한 설정이며, 개별 테스트 승인으로 세지 않는다.

### 컴파일러 경고 전역 제외

`strand.java-conventions`를 적용하는 프로젝트의 모든 `JavaCompile`에는 `-Xlint:all,-options`와 `-Xmaxwarns 0`이 적용된다. 즉 javac의 `options` lint 범주는 전역으로 제외된다.

라이브러리 모듈의 main `compileJava`는 컴파일러 출력을 수집해 경고가 하나라도 있으면 실패시킨다. `-Werror`를 직접 쓰지 않는 이유는 JSpecify의 `@NullMarked`가 `--release 8`에 없는 `ElementType.MODULE`을 대상으로 하기 때문이다. 다음 네 진단만 [`strand.library-conventions.gradle.kts`](../../build-logic/src/main/kotlin/strand.library-conventions.gradle.kts)의 `CompilerWarningException`으로 전역 허용한다.

| 허용 진단 | 사유 | 승인·재검토 |
| --- | --- | --- |
| `unknown enum constant ElementType.MODULE` | JSpecify `@NullMarked`의 `MODULE` 대상이 `--release 8`에 없음 | `ppzxc (#478)`, 2027-02-23 |
| `[options] source value 8 is obsolete and will be removed in a future release` | 의도한 Java 8 target을 javac가 알림 | `ppzxc (#478)`, 2027-02-23 |
| `[options] target value 8 is obsolete and will be removed in a future release` | 의도한 Java 8 target을 javac가 알림 | `ppzxc (#478)`, 2027-02-23 |
| `[options] To suppress warnings about obsolete options, use -Xlint:-options.` | 의도한 Java 8 target을 javac가 알림 | `ppzxc (#478)`, 2027-02-23 |

이 네 예외는 `compileJava`·main 소스 세트·release 8·진단 문자열이 모두 일치할 때만 적용되고, `reviewBy`가 지나면 자동으로 무효가 된다. 개별 소스 승인이 아니므로 642개에 포함하지 않으며, 승인 근거의 위치도 XML이 아니라 빌드 로직이다.

### 분석 대상 경로 제외

소스 수집과 분석 설정은 `build`, `.gradle`, `.git`, `generated`, `generated-sources`, `vendor`, `third-party`, `third_party` 같은 빌드 산출물·생성 코드·외부 반입 경로를 전역으로 제외한다. 해당 설정은 [`RepositorySources.kt`](../../build-logic/src/main/kotlin/io/github/ppzxc/strand/buildlogic/RepositorySources.kt), [`pmd.gradle`](../pmd/pmd.gradle), Error Prone의 `-XepExcludedPaths`에 있다. 경로 제외 역시 개별 승인 레코드로 세지 않는다.

## 검증과 갱신

- `./gradlew verifyPolicyRegistry`는 XML의 모든 레코드를 실제 소스 억제, SpotBugs 필터, PMD XPath와 대조하고 사유·승인자·`reviewBy`를 검사한다. `check`가 이 검증을 포함한다.
- 기준선을 갱신할 때는 같은 커밋에서 세 요소 수, SpotBugs `<Match>` 수, PMD `violationSuppressXPath` 수를 다시 세고 이 문서의 기준 커밋·집계일·표를 함께 고친다.
- 전역 제외가 바뀌면 해당 설정과 이 문서의 전역 제외 절을 함께 갱신하되, 전역 제외를 개별 레코드 수에 더하지 않는다.
- 이 문서에 642개 전체 목록이나 두 번째 승인 대장을 만들지 않는다.

## 관련 이슈

- [#543](https://github.com/ppzxc/strand/issues/543): 즉시 실행 가능한 예외 감소 작업.
- [#555](https://github.com/ppzxc/strand/pull/555): #543의 실행 결과를 병합한 PR. 일반 `<entry>`는 733개에서 624개로 순감 109개였다(제거 156건, 복원·조정 47건). 이 수치는 #543의 결과이며, 이 문서의 전체 642개와 구분한다.
- [#544](https://github.com/ppzxc/strand/issues/544): 실행 항목이 아닌 구조적 제약과 상시 정책을 다루는 상위 스펙.
- [#556](https://github.com/ppzxc/strand/issues/556): 이 기준선과 정책 문서 골격을 만든 티켓.
- [#557](https://github.com/ppzxc/strand/issues/557), [#558](https://github.com/ppzxc/strand/issues/558): 사유 기반 분류와 재검토 운영 규칙을 추가하는 후속 티켓.
