# 정적 분석 예외 정책

이 문서는 Strand의 정적 분석 예외를 사람이 검토하기 위한 상시 정책 문서다. 개별 예외를 모두 옮겨 적는 수기 원장이 아니라, 예외 규모의 기준선과 전역 제외를 설명하고 기계 판독 가능한 정본으로 안내한다.

## 정본과 문서 범위

- 개별 승인의 **사유·승인자·`reviewBy`의 정본은 같은 디렉터리의 [`policy-exceptions.xml`](policy-exceptions.xml)이다.** 이 문서의 수치나 설명이 XML과 다르면 XML을 기준으로 이 문서를 고친다.
- 이 문서는 642개 레코드를 다시 나열하지 않는다. 개별 위치·멤버·규칙·승인 내역은 XML과 실제 억제 설정에서 확인한다.
- 카테고리·소유자·개선 상태를 위한 XML 속성이나 레코드 종류를 새로 만들지 않는다. 이 문서는 XML 레지스트리를 대체하지 않는다.
- #556은 기준선과 문서 골격을, #557은 642개 전체의 사유 기반 분류와 ADR 제약 연결을 고정한다. #558은 담당자·사건 기반 재검토·결과 이력 운영 규칙을 추가한다.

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

## 사유 기반 분류

이 절은 642개 레코드를 규칙명이 아니라 각 레코드의 `reason`에 따라 여섯 그룹으로 나눈 결과다. 분류는 집계일 시점의 문서화된 판단이며 기계 검증되는 정본이 아니다. 개별 승인의 사유·승인자·`reviewBy`의 정본은 [`policy-exceptions.xml`](policy-exceptions.xml)이고, 이 문서에는 분류를 위한 CI·스키마·생성기를 추가하지 않는다. 전역 제외는 이 642개에 포함하지 않으며 뒤의 전역 제외 절에서만 센다.

### 판정 기준과 방법

- 규칙별로 대표적인 사유를 표기상·설명상의 시작점인 **기본 그룹**으로 정한 뒤, 사유가 다른 레코드만 **재분류**했다. 기본 그룹은 다수결이나 지배적 사유를 뜻하지 않으며, 기본 그룹에 남은 레코드도 규칙명으로 일괄 처리한 것이 아니라 사유를 확인한 결과다.
- 642개 모두 정확히 한 그룹에 속한다. 기본 그룹 유지 469건과 재분류 173건의 합은 642건이다.
- `언어·런타임 기준선`은 사유에 Java 8을 명시한 12건으로 엄격히 제한한다. Java 8과 무관한 JDK 런타임 API 형태는 이 그룹으로 넓히지 않고 도구·프레임워크 생명주기로 분류한다.
- 개별 판단 필요는 미분류가 아니라 여섯 그룹 중 하나다. 외부 계약·도구·기준선·아키텍처·저장소 정책으로 환원되지 않는 국소 판단을 억지로 다른 그룹에 넣지 않는다.

| 그룹 | 판정 기준 |
| --- | --- |
| API·프로토콜 계약 | 공개 API 이름·시그니처·상속 구조, 콜백의 checked exception 계약, 직렬화 호환성, 규격·프로토콜 식별자, 호출자에게 보이는 실패·취소 의미를 보존하는 사유. |
| 도구·프레임워크 생명주기 | JUnit·JMH·jqwik·ArchUnit·AssertJ·Netty 등 프레임워크 생명주기·API, JDK 런타임 API(SSLEngine/JSSE, Process, ManagementFactory, 리플렉션, ProtectionDomain, ServerSocketChannel, Runnable 계약 등), PMD·SpotBugs의 오탐·분석 한계, 커스텀 PMD 규칙의 AST·프레임워크 제약. |
| 언어·런타임 기준선 | 사유에 Java 8이 명시된 12건만 포함한다: 익명 클래스 diamond 3, ExecutorService·이벤트 루프의 try-with-resources 제약 4와 `ExecutorService.close` 부재 1, 선언형 try-with-resources 변수 2, Java 8 비호환 자원 별칭 2. |
| 아키텍처·자원 소유권 | `internal` 패키지·모듈 경계, core·전송 경계, 소유권 이전, 스레드 confinement·직렬화, identity 비교, 안전한 공개, 자원 정리·실패 격리. |
| 프로젝트 정책 충돌 | 저장소 고유 정책과 분석 규칙의 충돌로, 사유가 일반 주석 금지(STYLE-011)를 명시한 `UncommentedEmptyMethodBody` 10건만 해당한다. |
| 개별 판단 필요 | 위 다섯 그룹의 외부 제약으로 환원되지 않는 국소 설계·테스트 구조·가독성·성능 판단. 목록으로 남겨 개별 검토한다. |

### 그룹 총계

| 그룹 | 건수 |
| --- | ---: |
| API·프로토콜 계약 (API/protocol contract) | 76 |
| 도구·프레임워크 생명주기 (tool/framework lifecycle) | 128 |
| 언어·런타임 기준선 (language/runtime baseline) | 12 |
| 아키텍처·자원 소유권 (architecture/resource ownership) | 332 |
| 프로젝트 정책 충돌 (project-policy conflict) | 10 |
| 개별 판단 필요 (individual judgment) | 84 |
| **합계** | **642** |

검산: `76 + 128 + 12 + 332 + 10 + 84 = 642`. 레코드 종류별 합과도 다음과 같이 일치한다.

| 레코드 종류 | api | tool | language | arch | policy | judgment | 합계 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `<entry>` | 67 | 123 | 12 | 328 | 10 | 84 | 624 |
| `<spotbugs>` | 9 | 2 | 0 | 4 | 0 | 0 | 15 |
| `<pmdXPath>` | 0 | 3 | 0 | 0 | 0 | 0 | 3 |
| **합계** | **76** | **128** | **12** | **332** | **10** | **84** | **642** |

### 규칙별 소계와 기본 그룹

`기본`은 규칙의 대표적인 사유를 표기상·설명상의 시작점으로 삼은 그룹이며 다수결을 뜻하지 않는다. `재분류`는 기본 그룹과 최종 그룹이 다른 레코드 수다. 각 행의 여섯 그룹 합은 총계와 같고, 모든 행의 총계 합은 642다.

| 규칙 | 총계 | 기본 | api | tool | language | arch | policy | judgment | 재분류 |
| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `PMD.LoosePackageCoupling` | 113 | arch | 0 | 0 | 0 | 113 | 0 | 0 | 0 |
| `PMD.AvoidCatchingGenericException` | 80 | arch | 7 | 2 | 0 | 69 | 0 | 2 | 11 |
| `PMD.CloseResource` | 79 | arch | 0 | 54 | 5 | 20 | 0 | 0 | 59 |
| `PMD.LawOfDemeter` | 68 | judgment | 3 | 33 | 0 | 0 | 0 | 32 | 36 |
| `PMD.UncommentedEmptyMethodBody` | 38 | arch | 0 | 4 | 0 | 17 | 10 | 7 | 21 |
| `PMD.ShortMethodName` | 26 | api | 14 | 0 | 0 | 0 | 0 | 12 | 12 |
| `EmptyCatch` | 22 | arch | 2 | 0 | 0 | 20 | 0 | 0 | 2 |
| `PMD.UseConcurrentHashMap` | 22 | arch | 0 | 0 | 0 | 22 | 0 | 0 | 0 |
| `PMD.LongVariable` | 15 | api | 11 | 0 | 0 | 0 | 0 | 4 | 4 |
| `PMD.ArrayIsStoredDirectly` | 14 | arch | 0 | 0 | 0 | 13 | 0 | 1 | 1 |
| `PMD.AvoidInstantiatingObjectsInLoops` | 13 | arch | 0 | 0 | 0 | 6 | 0 | 7 | 7 |
| `PMD.PublicMemberInNonPublicType` | 13 | api | 7 | 0 | 0 | 4 | 0 | 2 | 6 |
| `THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION` | 12 | api | 12 | 0 | 0 | 0 | 0 | 0 | 0 |
| `FutureReturnValueIgnored` | 11 | arch | 1 | 0 | 0 | 10 | 0 | 0 | 1 |
| `UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR` | 11 | tool | 0 | 11 | 0 | 0 | 0 | 0 | 0 |
| `EI_EXPOSE_REP` | 8 | api | 4 | 0 | 0 | 4 | 0 | 0 | 4 |
| `PMD.CompareObjectsWithEquals` | 8 | arch | 0 | 0 | 0 | 8 | 0 | 0 | 0 |
| `PMD.TestClassWithoutTestCases` | 8 | tool | 0 | 8 | 0 | 0 | 0 | 0 | 0 |
| `PMD.OnlyOneReturn` | 7 | arch | 0 | 2 | 0 | 4 | 0 | 1 | 3 |
| `PMD.UseTryWithResources` | 7 | arch | 0 | 0 | 2 | 5 | 0 | 0 | 2 |
| `PMD.SignatureDeclareThrowsException` | 6 | api | 6 | 0 | 0 | 0 | 0 | 0 | 0 |
| `PMD.TooManyMethods` | 6 | judgment | 2 | 0 | 0 | 0 | 0 | 4 | 2 |
| `THROWS_METHOD_THROWS_RUNTIMEEXCEPTION` | 5 | arch | 2 | 0 | 0 | 3 | 0 | 0 | 2 |
| `try` | 5 | tool | 0 | 5 | 0 | 0 | 0 | 0 | 0 |
| `RV_RETURN_VALUE_IGNORED_BAD_PRACTICE` | 4 | arch | 0 | 0 | 0 | 4 | 0 | 0 | 0 |
| `PMD.LooseCoupling` | 3 | tool | 0 | 3 | 0 | 0 | 0 | 0 | 0 |
| `PMD.UseDiamondOperator` | 3 | language | 0 | 0 | 3 | 0 | 0 | 0 | 0 |
| `CT_CONSTRUCTOR_THROW` | 2 | arch | 0 | 0 | 0 | 2 | 0 | 0 | 0 |
| `DMI_RANDOM_USED_ONLY_ONCE` | 2 | judgment | 0 | 0 | 0 | 0 | 0 | 2 | 0 |
| `EI_EXPOSE_REP2` | 2 | arch | 0 | 0 | 0 | 2 | 0 | 0 | 0 |
| `ImmutableMemberCollection` | 2 | judgment | 0 | 0 | 0 | 0 | 0 | 2 | 0 |
| `PMD.ExcessiveImports` | 2 | judgment | 0 | 0 | 0 | 0 | 0 | 2 | 0 |
| `PMD.ShortVariable` | 2 | api | 2 | 0 | 0 | 0 | 0 | 0 | 0 |
| `SF_SWITCH_FALLTHROUGH` | 2 | tool | 0 | 2 | 0 | 0 | 0 | 0 | 0 |
| `TryWithResourcesVariable` | 2 | language | 0 | 0 | 2 | 0 | 0 | 0 | 0 |
| `ForEachIterable` | 1 | tool | 0 | 1 | 0 | 0 | 0 | 0 | 0 |
| `NullAway.Init` | 1 | arch | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `PMD.AtLeastOneConstructor` | 1 | judgment | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| `PMD.AvoidStringBufferField` | 1 | arch | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `PMD.AvoidUsingVolatile` | 1 | arch | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `PMD.CognitiveComplexity` | 1 | judgment | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| `PMD.CyclomaticComplexity` | 1 | judgment | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| `PMD.DataClass` | 1 | api | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| `PMD.GodClass` | 1 | judgment | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| `PMD.MissingStaticMethodInNonInstantiatableClass` | 1 | judgment | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| `PMD.NullAssignment` | 1 | arch | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `PMD.PreserveStackTrace` | 1 | api | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| `PMD.UseVarargs` | 1 | judgment | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| `ReferenceEquality` | 1 | arch | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `SystemOut` | 1 | arch | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| `category/java/bestpractices.xml/LooseCoupling` | 1 | tool | 0 | 1 | 0 | 0 | 0 | 0 | 0 |
| `category/java/codestyle.xml/AtLeastOneConstructor` | 1 | tool | 0 | 1 | 0 | 0 | 0 | 0 | 0 |
| `category/java/design.xml/LawOfDemeter` | 1 | tool | 0 | 1 | 0 | 0 | 0 | 0 | 0 |
| `serial` | 1 | api | 1 | 0 | 0 | 0 | 0 | 0 | 0 |
| **합계** | **642** | | **76** | **128** | **12** | **332** | **10** | **84** | **173** |

### 재분류 상세

아래는 기본 그룹과 다른 173건의 규칙별 건수와 사유 패턴이다. 규칙별 기본 그룹과 재분류 수는 위 소계표와 같으며, 레코드별 위치·멤버·사유는 이 문서에 복사하지 않고 정본 XML에서 확인한다.

| 규칙 | 기본 | 재분류 | 사유 패턴 |
| --- | --- | ---: | --- |
| `PMD.AvoidCatchingGenericException` | arch | 11 | api 7(공개 리스너·콜백·실패 의미 보존); tool 2(`Runnable`의 JDK 계약); judgment 2(테스트 결과 변환) |
| `PMD.CloseResource` | arch | 59 | tool 54(JUnit fixture 정리와 PMD cleanup 추적 한계); language 5(Java 8 명시) |
| `PMD.LawOfDemeter` | judgment | 36 | api 3(공개 접근자·API 동작 검증); tool 33(JDK·Netty·JUnit·AssertJ·JSSE API 직접 사용) |
| `PMD.UncommentedEmptyMethodBody` | arch | 21 | tool 4(JSSE 위임과 Netty `ChannelInitializer` 생명주기); policy 10(주석 금지 정책); judgment 7(국소 no-op 구현) |
| `PMD.ShortMethodName` | api | 12 | judgment 12(내부 `of`·`id` 명명 관행) |
| `EmptyCatch` | arch | 2 | api 2(`ResultCompletion` 리스너 의미 보존) |
| `PMD.LongVariable` | api | 4 | judgment 4(내부 진단명·명확성) |
| `PMD.ArrayIsStoredDirectly` | arch | 1 | judgment 1(테스트 전용 private varargs 배열) |
| `PMD.AvoidInstantiatingObjectsInLoops` | arch | 7 | judgment 7(국소 테스트·시나리오 설계) |
| `PMD.PublicMemberInNonPublicType` | api | 6 | arch 4(내부 테스트 fixture 제어 API); judgment 2(PMD 메서드 수 제한에 맞춘 국소 클래스 배치) |
| `FutureReturnValueIgnored` | arch | 1 | api 1(`ResultCompletion` 취소 의미 보존) |
| `EI_EXPOSE_REP` | api | 4 | arch 4(테스트 fixture의 가변 엔드포인트 노출) |
| `PMD.OnlyOneReturn` | arch | 3 | tool 2(JDK 코드 소스·패키지 메타데이터 API); judgment 1(테스트 accept 결과 표현) |
| `PMD.UseTryWithResources` | arch | 2 | language 2(Java 8 비호환 자원 별칭) |
| `PMD.TooManyMethods` | judgment | 2 | api 2(공개 API 표면 유지) |
| `THROWS_METHOD_THROWS_RUNTIMEEXCEPTION` | arch | 2 | api 2(호출자에게 보이는 resolver 실패 동일성) |

### 중점 검토

#### `CloseResource` 79건

규칙 전체를 Java 8 탓으로 돌리지 않았다. 사유에 Java 8이 명시된 5건만 언어·런타임 기준선이다.

| 최종 그룹 | 건수 | 사유 |
| --- | ---: | --- |
| language | 5 | 사유에 Java 8이 명시된 5건. `NettyAppExample`·`NettyWebSocketExample`·`NioAppExample`·`TcpClientExample`의 `ExecutorService`·이벤트 루프 try-with-resources 제약과 `NioStrandBuilderTest`의 `ExecutorService.close` 부재. |
| tool | 54 | 51건은 테스트 fixture가 try-with-resources 또는 테스트 메서드 종료 후 닫히는 JUnit 생명주기, 2건은 PMD가 cleanup list·`@AfterEach`를 추적하지 못하는 한계, 1건은 `@AfterEach`가 닫는 TLS passage로의 이전. |
| arch | 20 | 소켓·통로·이벤트 루프의 소유권 이전, 대여, 레지스트리 관리, 정리 순서, 실패 시 close. |
| **합계** | **79** | |

#### `LoosePackageCoupling` 113건

113건 모두 `internal` 패키지·모듈 경계를 사유로 하는 아키텍처·자원 소유권이다. `core`만의 문제가 아니며, 실제 위치는 다음과 같다.

| 모듈 | 건수 | 주요 사유 |
| --- | ---: | --- |
| `strand-netty` | 46 | `netty.internal`의 채널·budget·progress·serial executor·TLS·WebSocket 타입 접근. |
| `strand-nio` | 46 | NIO facade와 전송 구현이 자신의 `nio.internal` passage·budget·progress 타입에 접근. |
| `strand-test-integration` | 15 | 테스트가 `nio.internal`의 `ControlledPassage`·`NioTestSupport`·TLS 지원을 의도적으로 사용. |
| `strand-core` | 3 | `CoreArchitectureTest`와 위반 표본이 NIO·Netty `internal` 참조를 검사. 제품 `core` 구현의 예외가 아니다. |
| `strand-test-conformance` | 2 | 적합성 하네스가 NIO·Netty 내부 wire 타입을 의도적으로 구동. |
| `strand-support-examples` | 1 | 교차 전송 TLS 테스트가 NIO testFixtures를 사용. |
| **합계** | **113** | |

#### 콜백 checked exception 18건

`THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION` 12건(일반 6 + SpotBugs 6)과 `PMD.SignatureDeclareThrowsException` 6건은 모두 API·프로토콜 계약이다. NIO·Netty의 `ConnectionHandlerFactory.create`, `CredentialVerifier.verify`, `RequestHandler.handle`는 실제로 `throws Exception`을 선언한다. 엔진은 이 checked application·provider failure를 preparation·authentication·request 실패 경로로 보고하므로, 시그니처를 좁히면 지원하는 콜백 구현이 깨진다.

#### JUnit·JMH·jqwik·Netty 생명주기

- `UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR` 11건: JMH `@Setup` 7건, JUnit이 생성한 테스트 인스턴스의 fixture 할당 4건. 모두 도구·프레임워크 생명주기다.
- `PMD.TestClassWithoutTestCases` 8건: `@TransportTest`가 JUnit `@ParameterizedTest` 합성 애너테이션이라는 7건과 jqwik `@Property` 1건. PMD가 테스트 엔진·합성 애너테이션을 인식하지 못하는 도구 한계다.
- `CloseResource`의 fixture 정리 54건과 `UncommentedEmptyMethodBody`의 테스트용 Netty `ChannelInitializer` 3건(`EmptyChannelInitializer` 1건과 `TlsProbeRun`의 익명 초기화기 2건)도 같은 그룹이다.
- `LawOfDemeter`의 JUnit·AssertJ·Netty·JDK·JSSE 직접 호출 33건도 프레임워크·런타임 API 제약으로 같은 그룹이다.

### 개별 판단 필요 84건

규칙명만으로 분류하기 어렵고 사유를 읽어도 외부 계약·도구·기준선·아키텍처·저장소 정책으로 환원되지 않는 항목이다. 아래 84건은 개별 판단 필요로 집계한다. 이 목록은 정본 XML을 찾기 위한 색인이며 두 번째 승인 대장이 아니다. 규칙과 위치·멤버의 안정 키로 XML 레코드를 찾고, 사유 원문과 승인·`reviewBy`는 XML에서 확인한다. 분류는 집계일 시점의 문서화된 판단이며, 이 색인을 검증하는 CI·스키마·생성기는 추가하지 않는다.

| 규칙 | 위치·멤버 |
| --- | --- |
| `PMD.TooManyMethods` | `strand-support-benchmark/src/jmh/java/io/github/ppzxc/strand/core/internal/BenchSupport.java — BenchSupport` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/ConformanceReport.java — ConformanceReport` |
| `PMD.ArrayIsStoredDirectly` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/ConformanceReport.java — ConformanceReport.PathOutcomes#<init>(String,VectorOutcome[])` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/FrameDescribe.java — FrameDescribe#describeFrame(DecodedFrame,boolean)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/FrameQuery.java — FrameQuery#encode(JsonObject)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/FrameQuery.java — FrameQuery#expected(JsonObject)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/FrameQuery.java — FrameQuery#isSupported(JsonObject)` |
| `PMD.ShortMethodName` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/FrameQuery.java — FrameQuery#of(JsonObject)` |
| `PMD.AvoidCatchingGenericException` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/NioVectorRunner.java — NioVectorRunner#evaluate(ConformanceVector,String)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/RawVectors.java — RawVectors` |
| `PMD.ShortMethodName` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/RequirementIndex.java — RequirementIndex.Keyword#of(String)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/RequirementRecords.java — RequirementRecords` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/RequirementScan.java — RequirementScan` |
| `PMD.ShortMethodName` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/StepKind.java — StepKind#of(JsonObject)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/StepSpec.java — StepSpec#inbound(StepKind.Inbound)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/StepSpec.java — StepSpec#unsupportedParts(Function<JsonObject,List<String>>)` |
| `PMD.LawOfDemeter` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/VectorRunner.java — VectorRunner` |
| `PMD.AvoidCatchingGenericException` | `strand-test-conformance/src/test/java/io/github/ppzxc/strand/test/conformance/VectorRunner.java — VectorRunner#evaluate(ConformanceVector,String,Medium)` |
| `PMD.ShortMethodName` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/CollectionSpace.java — CollectionSpace#of(int,int)` |
| `PMD.LongVariable` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/EndpointConfig.java — EndpointConfig#DEFAULT_FRAME_SIZE` |
| `PMD.ShortMethodName` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/EndpointOutput.java — EndpointOutput#id()` |
| `PMD.LongVariable` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/HelloParams.java — HelloParams#MAX_FRAME_SIZE_UPPER_LIMIT` |
| `PMD.ShortMethodName` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/OutboundMessage.java — OutboundMessage#of(byte[])` |
| `PMD.LongVariable` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/OwnRequestLedger.java — OwnRequestLedger.RequestState#NUMBERED_UNWRITTEN` |
| `PMD.LongVariable` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/OwnRequestLedger.java — OwnRequestLedger.RequestState#QUEUED_WITHOUT_NUMBER` |
| `PMD.ShortMethodName` | `strand-core/src/main/java/io/github/ppzxc/strand/core/internal/WriteQueueLimit.java — WriteQueueLimit#of(long,long,long,long)` |
| `DMI_RANDOM_USED_ONLY_ONCE` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/EndpointOutboxOrderTest.java — EndpointOutboxOrderTest.Scenario#<init>(long)` |
| `PMD.AvoidInstantiatingObjectsInLoops` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/EndpointOutboxOrderTest.java — EndpointOutboxOrderTest.Scenario#run()` |
| `PMD.LawOfDemeter` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/EndpointStreamSplitPart0.java — EndpointStreamSplitPart0` |
| `PMD.LawOfDemeter` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/EndpointStreamSplitTest.java — EndpointStreamSplitTest` |
| `DMI_RANDOM_USED_ONLY_ONCE` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/EndpointTicketOrderTest.java — EndpointTicketOrderTest.Scenario#<init>(long)` |
| `PMD.LawOfDemeter` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/FramePropertiesPart2.java — FramePropertiesPart2` |
| `PMD.LawOfDemeter` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/OwnRequestLedgerPart0.java — OwnRequestLedgerPart0` |
| `PMD.LawOfDemeter` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/OwnRequestLedgerPart1.java — OwnRequestLedgerPart1` |
| `PMD.LawOfDemeter` | `strand-core/src/test/java/io/github/ppzxc/strand/core/internal/OwnRequestLedgerPart2.java — OwnRequestLedgerPart2` |
| `PMD.ExcessiveImports` | `strand-support-examples/src/main/java/io/github/ppzxc/strand/support/examples/NettyAppExample.java — NettyAppExample` |
| `PMD.CognitiveComplexity` | `strand-support-examples/src/main/java/io/github/ppzxc/strand/support/examples/NettyAppExample.java — NettyAppExample#run(NettySecurity,NettySecurity,Transport)` |
| `PMD.ExcessiveImports` | `strand-support-examples/src/main/java/io/github/ppzxc/strand/support/examples/NioAppExample.java — NioAppExample` |
| `PMD.AvoidInstantiatingObjectsInLoops` | `strand-support-examples/src/test/java/io/github/ppzxc/strand/support/examples/ExamplesUseTheTransportModuleTest.java — ExamplesUseTheTransportModuleTest#noExampleCallsTheEndpointDirectly()` |
| `PMD.AvoidInstantiatingObjectsInLoops` | `strand-support-examples/src/test/java/io/github/ppzxc/strand/support/examples/ExamplesUseTheTransportModuleTest.java — ExamplesUseTheTransportModuleTest#noExampleImportsAnInternalPackage()` |
| `PMD.AvoidInstantiatingObjectsInLoops` | `strand-support-examples/src/test/java/io/github/ppzxc/strand/support/examples/ExamplesUseTheTransportModuleTest.java — ExamplesUseTheTransportModuleTest#noExampleReferencesTheEndpointTypeItself()` |
| `PMD.MissingStaticMethodInNonInstantiatableClass` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/app/AppTypes.java — AppTypes` |
| `PMD.LawOfDemeter` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/app/NettyRig.java — NettyRig#client(ClientSetup)` |
| `PMD.LawOfDemeter` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/app/NettyRig.java — NettyRig#server(ServerSetup)` |
| `PMD.LawOfDemeter` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/app/NioRig.java — NioRig#client(ClientSetup)` |
| `PMD.LawOfDemeter` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/app/NioRig.java — NioRig#server(ServerSetup)` |
| `PMD.TooManyMethods` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/netty/TcpFixture.java — TcpFixture` |
| `PMD.TooManyMethods` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/netty/TlsFixture.java — TlsFixture` |
| `PMD.LawOfDemeter` | `strand-test-integration/src/test/java/io/github/ppzxc/strand/test/integration/netty/TlsProbe.java — TlsProbe.CloseResult#<init>(Result,boolean[])` |
| `PMD.CyclomaticComplexity` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadCli.java — LoadCli#dispatch(List<String>,PrintStream,PrintStream)` |
| `PMD.AtLeastOneConstructor` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadLatencyMetrics.java — LoadLatencyMetrics` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadPacer.java — LoadPacer#runOpen(List<LoadClientSide.LoadConnection>)` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadProcessRunner.java — LoadProcessRunner#awaitLoadGen(Process,ChildProcess.Lines,StderrCapture,Process,ChildProcess.Lines,StderrCapture)` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadProcessRunner.java — LoadProcessRunner#recordLoadGenLine(String,Process,ChildProcess.Lines,StderrCapture,LoadGenProgress)` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadProcessRunner.java — LoadProcessRunner#sampleSoakIfDue(Process,ChildProcess.Lines,StderrCapture,LoadGenProgress)` |
| `ImmutableMemberCollection` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadProcessRunner.java — LoadProcessRunner.Result` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadRunReport.java — LoadRunReport#buildResult(RunConfig,List<JsonObject>,Double,double)` |
| `PMD.AvoidInstantiatingObjectsInLoops` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadRunReport.java — LoadRunReport#seriesJson(List<JsonObject>)` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/LoadSoakCommand.java — LoadSoakCommand#plan(RunConfig,PrintStream)` |
| `ImmutableMemberCollection` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/MatrixRunner.java — MatrixRunner.RunOptions` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/Orchestrator.java — Orchestrator#executeSoak()` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/ServerRole.java — ServerRole#respondAfterDelay(RunConfig,Runnable)` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/StallProbe.java — StallProbe#detectStall(Process,Process,ChildProcess.Lines,StderrCapture,long)` |
| `PMD.LawOfDemeter` | `strand-support-load/src/main/java/io/github/ppzxc/strand/support/load/StallProbe.java — StallProbe#stallJson(StallMeasurement)` |
| `PMD.GodClass` | `strand-support-load/src/test/java/io/github/ppzxc/strand/support/load/LoadCliTest.java — LoadCliTest` |
| `PMD.TooManyMethods` | `strand-support-load/src/test/java/io/github/ppzxc/strand/support/load/LoadCliTest.java — LoadCliTest` |
| `PMD.PublicMemberInNonPublicType` | `strand-netty/src/main/java/io/github/ppzxc/strand/netty/ConnectionFacade.java — ConnectionFacade` |
| `PMD.PublicMemberInNonPublicType` | `strand-netty/src/main/java/io/github/ppzxc/strand/netty/internal/TlsHandshake.java — TlsHandshake` |
| `PMD.ShortMethodName` | `strand-netty/src/main/java/io/github/ppzxc/strand/netty/internal/TlsSizes.java — TlsSizes#of(SSLContext)` |
| `PMD.ShortMethodName` | `strand-netty/src/main/java/io/github/ppzxc/strand/netty/internal/WebSocketStatus.java — WebSocketStatus#of(CloseReason)` |
| `PMD.ShortMethodName` | `strand-nio/src/main/java/io/github/ppzxc/strand/nio/internal/TcpPassage.java — TcpPassage#of(SocketChannel)` |
| `PMD.ShortMethodName` | `strand-nio/src/main/java/io/github/ppzxc/strand/nio/internal/TcpPassage.java — TcpPassage#of(SocketChannel,int)` |
| `PMD.ShortMethodName` | `strand-nio/src/main/java/io/github/ppzxc/strand/nio/internal/TlsSizes.java — TlsSizes#of(SSLContext)` |
| `PMD.AvoidInstantiatingObjectsInLoops` | `strand-nio/src/test/java/io/github/ppzxc/strand/nio/CloseAbortRace.java — CloseAbortRace#run(List<NioStrandConnection>)` |
| `PMD.UseVarargs` | `strand-nio/src/test/java/io/github/ppzxc/strand/nio/ConnectionEngineFailureTest.java — ConnectionEngineFailureTest#connectionWith(ConnectionParams.PassageOpener,Observed,OwnerBudgets[])` |
| `PMD.OnlyOneReturn` | `strand-nio/src/test/java/io/github/ppzxc/strand/nio/NioConnectAttemptFixture.java — NioConnectAttemptFixture#socketWasAccepted(ServerSocket)` |
| `PMD.AvoidInstantiatingObjectsInLoops` | `strand-nio/src/test/java/io/github/ppzxc/strand/nio/NioUnreleasedHandlerTest.java — NioUnreleasedHandlerTest#concurrentClaimsTransferTheOwnershipToExactlyOneCaller()` |
| `PMD.UncommentedEmptyMethodBody` | `strand-netty/src/main/java/io/github/ppzxc/strand/netty/NettyStrandClient.java — NettyStrandClient.Builder#collectMissing(List<String>)` |
| `PMD.UncommentedEmptyMethodBody` | `strand-netty/src/test/java/io/github/ppzxc/strand/netty/NettySaturationTest.java — NettySaturationTest.CapturingHandler#flush()` |
| `PMD.UncommentedEmptyMethodBody` | `strand-netty/src/test/java/io/github/ppzxc/strand/netty/NettyServerRig.java — NettyServerRig.IgnoredPreparationObserver#ready(NettyStrandConnection)` |
| `PMD.UncommentedEmptyMethodBody` | `strand-netty/src/test/java/io/github/ppzxc/strand/netty/NettyServerRig.java — NettyServerRig.IgnoredPreparationObserver#failed(PreparationFailure)` |
| `PMD.UncommentedEmptyMethodBody` | `strand-netty/src/test/java/io/github/ppzxc/strand/netty/NettyStrandUsageTest.java — NettyStrandUsageTest.CapturingHandler#flush()` |
| `PMD.UncommentedEmptyMethodBody` | `strand-netty/src/test/java/io/github/ppzxc/strand/netty/NettyStrandUsageTest.java — NettyStrandUsageTest.CapturingHandler#close()` |
| `PMD.UncommentedEmptyMethodBody` | `strand-nio/src/main/java/io/github/ppzxc/strand/nio/NioStrandClient.java — NioStrandClient.Builder#collectMissing(List<String>)` |

### 애매한 경계와 채택한 판정

다음은 두 그룹에 걸칠 수 있는 경계다. 총계는 아래 채택 판정으로 확정한 값이며, 대안을 채택하지 않았다는 뜻이다. 관련 변경이 생기면 해당 항목을 개별 재검토한다.

1. **JDK 런타임 API와 인터럽트**: `LawOfDemeter`의 JDK·JSSE 직접 호출, `OnlyOneReturn`의 JDK 메타데이터 접근, `UncommentedEmptyMethodBody`의 JSSE 위임, `AvoidCatchingGenericException`의 `Runnable` 계약은 Java 8과 무관하므로 언어·런타임 기준선으로 넓히지 않고 도구·프레임워크 생명주기에 둔다. `OnlyOneReturn`의 인터럽트 상태 복원은 스레드 상태 소유권으로 보아 아키텍처·자원 소유권에 둔다.
2. **`LawOfDemeter` 테스트 전용·무경계 32건**: `no product boundary is crossed`류를 PMD 오탐으로 보지 않고 국소 테스트 설계로 보아 개별 판단 필요에 둔다.
3. **`CloseResource`의 `TlsPassageTest#openPair(SSLContext,String)`**: loopback 채널이 TLS passage로 이전되고 `@AfterEach`가 닫는 fixture 정리로 보아 도구·프레임워크 생명주기에 둔다. 소유권 이전만 강조하면 아키텍처·자원 소유권으로 읽을 수 있다.
4. **내부 명명 16건**: `ShortMethodName`의 내부 `of`·`id` 12건과 `LongVariable`의 내부 진단명 4건은 공개 계약이 아닌 명명 관행으로 보아 개별 판단 필요에 둔다.
5. **`PublicMemberInNonPublicType` 테스트 fixture 4건**(`ControlledCapacity`, `ControlledObservation`, `InMemoryControls`, `InMemoryState`): 테스트 전용 설계가 아니라 내부 패키지의 테스트 제어 API로 보아 아키텍처·자원 소유권에 둔다.
6. **`AvoidInstantiatingObjectsInLoops`의 `ExamplesUseTheTransportModuleTest` 3건**: 소스 파일을 독립적으로 디코딩·검사하는 테스트 구현 필요로 보아 개별 판단 필요에 둔다. 사유가 저장소의 명시적 정책을 인용하지 않으므로 프로젝트 정책 충돌로 세지 않는다.
7. **`ForEachIterable`의 `ResourceProbe#hasScheduledTasks(EventLoopGroup)`**: `avoids PMD.CloseResource on EventExecutor owners`를 PMD 오탐 회피로 보아 도구·프레임워크 생명주기에 둔다. 분석 규칙 간 충돌로 볼 여지는 남긴다.
8. **`LoadCli`의 `SystemOut`·`AvoidCatchingGenericException`**: 프로세스 표준 스트림과 CLI 경계를 아키텍처·자원 소유권에 둔다. CLI 국소 설계로 보면 개별 판단 필요로 읽을 수 있다.
9. **재현성 관련 3건**: `DMI_RANDOM_USED_ONLY_ONCE`의 시드 생성기 2건과 golden trace의 `AvoidInstantiatingObjectsInLoops` 1건은 사유가 재현성 정책(VER-014/DET-002)을 명시하지 않으므로 개별 판단 필요에 둔다.
10. **`TooManyMethods`의 `TcpFixture`·`TlsFixture`**: 테스트 fixture의 seam 유지라는 국소 테스트 설계로 보아 개별 판단 필요에 둔다.

## ADR 제약과 분류의 경계

이 분류는 기존 아키텍처 결정을 바꾸지 않는다. 아래 ADR이 정한 제약은 그대로이며, 분류는 관련 예외를 해당 결정과 연결할 뿐이다.

### ADR-0001: Java 8 기준선

[ADR-0001](../../docs/adr/0001-java-8-baseline.md)은 `examples`를 뺀 전 모듈의 `--release 8`과 대외 Java 8 이상 지원을 유지한다. 언어·런타임 기준선 12건은 모두 사유에 Java 8을 명시한 항목이며 이 결정에 직접 연결된다: `CloseResource` 5, `UseDiamondOperator` 3, `TryWithResourcesVariable` 2, `UseTryWithResources` 2다.

ADR-0001의 재검토 조건은 다음 셋이다. 이 중 하나가 발생할 때 기준선을 다시 결정한다.

1. 고정한 컴파일 JDK의 후속 LTS에서 `--release 8`이 제거된다.
2. JUnit 5.x 유지보수가 끝난다.
3. 2030-12 벤더 지원 종료에 이른다.

이 문서는 Java 11 이상 상향을 제안하거나 승인하지 않는다.

### ADR-0003: `core` 구현은 `internal` 패키지

[ADR-0003](../../docs/adr/0003-core-구현은-internal-패키지에-둔다.md)은 `strand-core` 상태 기계 구현을 `io.github.ppzxc.strand.core.internal`에 두고, 그 클래스를 공개 API가 아닌 것으로 규정한다. 적합성 러너 접근을 위해 `public`이어도 호환성 약속 대상이 아니며, japicmp는 `*.internal`·`*.internal.*`을 제외한다. `module-info.java` 없이 패키지 이름으로만 구분한다.

`LoosePackageCoupling` 113건은 이 `internal` 경계와 연결된다. 다만 `core` 제품 코드만의 문제가 아니라 NIO·Netty의 내부 패키지와 전송 모듈 경계, 테스트·적합성 하네스의 의도적 내부 접근이 대부분이다. 내부 클래스를 공개로 승격하거나 `module-info`를 도입할 때 ADR-0003을 갱신하며, 이 문서는 그 승격이나 도입을 결정하지 않는다.

### ADR-0006: `core`는 사용 환경을 모른다

[ADR-0006](../../docs/adr/0006-core는-사용-환경을-모른다.md)은 `core`를 바이트 상태 기계로 제한하고 입력을 스트림 입력과 단위 입력으로만 둔다. TCP·WebSocket이라는 사용 환경 지식과 WebSocket Close·텍스트 구분·조각 모으기는 전송 모듈의 책임이다.

아키텍처·자원 소유권의 core·전송 경계 항목은 이 결정을 전제로 한다. 경고를 없애려고 사용 환경 지식을 `core`로 옮기거나 전송 모듈 경계를 바꾸지 않는다. 새 통로를 붙이거나 core·전송 경계를 실제로 바꾸는 설계 변경이 있을 때 관련 ADR을 갱신한다.

### 이 문서가 결정하지 않는 것

- Java 11 이상 상향 또는 그 실행 계획
- API v2, `Result<T, E>` 도입, 내부 API 공개, `module-info.java` 도입
- `core`에 사용 환경 지식 추가 또는 전송 모듈 경계 변경
- PMD·SpotBugs·Error Prone 규칙 추가·제거, 전역 제외 변경, 정책 레지스트리 스키마·분석 규칙 변경

## 전역 제외

전역 제외는 특정 파일·타입·멤버를 승인하는 대신 규칙, 진단 범주 또는 분석 경로 전체를 끄는 설정이다. **전역 제외는 642개의 개별 승인 레코드와 합산하거나 이중 집계하지 않는다.** 반대로 전역 제외로 사라진 경고를 개별 예외가 제거된 실적으로 세지 않는다.

### PMD 전역 규칙 제외

`config/pmd/`의 규칙 세트에서 다음 규칙을 전역으로 제외한다. 테스트·JMH 규칙은 기본 규칙을 상속하므로, 아래 추가 제외는 해당 소스 세트에만 적용된다.

| 설정 파일 | 적용 범위 | 제외 규칙 |
| --- | --- | --- |
| `pmd-java.xml` | 모든 소스 세트가 상속하는 기본값 | `CommentDefaultAccessModifier`, `LocalVariableDeclarationShouldBeAtStartOfBlock`, `CommentRequired`, `CommentContent`, `DoNotUseThreads` |
| `pmd-java-test.xml` | `test`, `testFixtures` | 기본 제외에 더해 `AtLeastOneConstructor`, `AvoidDuplicateLiterals`, `UnitTestContainsTooManyAsserts`, `UseConcurrentHashMap` |
| `pmd-java-jmh.xml` | `jmh` | 기본 제외에 더해 `AtLeastOneConstructor` |

`DoNotUseThreads`의 설명에는 Strand가 J2EE 웹 애플리케이션이 아닌 독립 라이브러리라는 사유와 2027-10-31 재검토일이 규칙 세트에 직접 적혀 있다. 이 재검토일은 CI가 만료를 강제하지 않는 설정 설명상 날짜이며, 담당자가 만료 전에 직접 재검토한다. `CommentRequired`·`CommentContent` 제외는 저장소의 Java 주석·Javadoc 금지 정책과 충돌하지 않게 하는 설정이다. 테스트 규칙의 제외 사유는 `pmd-java-test.xml`의 설명에, JMH의 `AtLeastOneConstructor` 제외 사유는 `pmd-java-jmh.xml`의 설명에 있다.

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

`Varifier`·`TraditionalJavadocToMarkdown`·`BooleanParameter`의 설정 주석에는 승인 `ppzxc (#512)`와 재검토일 2027-02-23이 적혀 있다. 이 날짜는 XML 레지스트리의 `reviewBy`가 아니라 전역 Error Prone 설정의 재검토일이며, CI가 만료를 강제하지 않는다. 담당자가 만료 전에 설정 주석과 사유를 직접 재검토한다.

그 밖에 Error Prone에는 다음 전역 범위 설정이 있다.

- `-XepExcludedPaths`는 `generated`, `generated-sources`, `vendor`, `third-party`, `third_party` 경로를, `-XepDisableWarningsInGeneratedCode`는 생성 코드의 경고를 제외한다.
- 배포하지 않는 부하 하네스 `strand-support-load`에는 [`strand.load-conventions.gradle.kts`](../../build-logic/src/main/kotlin/strand.load-conventions.gradle.kts)가 `-Xep:Java8ApiChecker:OFF`를 추가한다. 이 모듈은 Java 8 산출물이 아니라 toolchain 버전으로 컴파일하기 때문이다.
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

이 네 예외는 `compileJava`·main 소스 세트·release 8·진단 문자열이 모두 일치할 때만 적용되고, `reviewBy`가 지나면 자동으로 무효가 된다. 개별 소스 승인이 아니므로 642개에 포함하지 않으며, 승인 근거의 위치도 XML이 아니라 빌드 로직이다. `reviewBy` 2027-02-23은 첫 정기 검토 2027-03-31보다 빠르므로 담당자가 만료 전에 별도로 처리한다(아래 전역 설정 만료 처리).

### 분석 대상 경로 제외

소스 수집과 분석 설정은 `build`, `.gradle`, `.git`, `generated`, `generated-sources`, `vendor`, `third-party`, `third_party` 같은 빌드 산출물·생성 코드·외부 반입 경로를 전역으로 제외한다. 해당 설정은 [`RepositorySources.kt`](../../build-logic/src/main/kotlin/io/github/ppzxc/strand/buildlogic/RepositorySources.kt), [`pmd.gradle`](../pmd/pmd.gradle), Error Prone의 `-XepExcludedPaths`에 있다. 경로 제외 역시 개별 승인 레코드로 세지 않는다.

## 검증과 갱신

- `./gradlew verifyPolicyRegistry`는 XML의 모든 레코드를 실제 소스 억제, SpotBugs 필터, PMD XPath와 대조하고 사유·승인자·`reviewBy`를 검사한다. `check`가 이 검증을 포함한다.
- 기준선을 갱신할 때는 같은 커밋에서 세 요소 수, SpotBugs `<Match>` 수, PMD `violationSuppressXPath` 수를 다시 세고 이 문서의 기준 커밋·집계일·표를 함께 고친다.
- 기준선·분류·개별 판단 색인을 바꾸면 아래 수동 산술·색인 검증을 저장소 루트에서 실행하고, 재분류 사유는 사람이 다시 판정한다.
- 전역 제외가 바뀌면 해당 설정과 이 문서의 전역 제외 절을 함께 갱신하되, 전역 제외를 개별 레코드 수에 더하지 않는다.
- 이 문서에 642개 전체 목록이나 두 번째 승인 대장을 만들지 않는다.

### 수동 산술·색인 검증

아래 스니펫은 CI가 아니라 유지관리자가 저장소 루트에서 직접 실행하는 읽기 전용 Python 3 수동 검사다. 표준 라이브러리만 쓰며 저장소를 바꾸지 않는다. 레지스트리 종류별 수, 규칙별 표의 행·총계와 그룹 합계, 재분류 합계, 그룹 총계, 개별 판단 색인의 안정 키 유일성과 XML 해석을 확인한다. 반대로 사유를 어느 그룹으로 판정했는지가 타당한지 같은 사람의 분류 의미론은 검증하지 않으므로, 통과해도 재분류 사유는 사람이 다시 판정한다.

```bash
python3 - <<'PY'
import re
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

GROUPS = ("api", "tool", "language", "arch", "policy", "judgment")
EXPECTED_TYPES = {"entry": 624, "spotbugs": 15, "pmdXPath": 3}
EXPECTED_GROUPS = dict(zip(GROUPS, (76, 128, 12, 332, 10, 84)))
TOTAL = 642
RECLASSIFIED = 173


def data_rows(table):
    return [row for row in table[1:]
            if any(row) and not all(re.fullmatch(r":?-+:?", c) for c in row if c)]


text = Path("config/policy/README.md").read_text(encoding="utf-8")
tables, current = [], []
for line in text.splitlines():
    if line.startswith("|"):
        current.append([c.strip().replace("`", "").replace("*", "")
                        for c in line.strip().strip("|").split("|")])
    elif current:
        tables.append(current)
        current = []
if current:
    tables.append(current)


def table(header):
    return next(t for t in tables if t[0] == header)


root = ET.parse("config/policy/policy-exceptions.xml").getroot()
xml_types = Counter(e.tag for e in root)
assert dict(xml_types) == EXPECTED_TYPES, xml_types
assert sum(xml_types.values()) == TOTAL

doc_types = {}
for kind, element, count, _ in data_rows(
        table(["레코드 종류", "XML 요소", "건수", "적용 대상과 의미"])):
    element = element.strip("<>")
    if element in EXPECTED_TYPES:
        doc_types[element] = int(count)
    if kind == "합계":
        assert int(count) == TOTAL
assert doc_types == EXPECTED_TYPES, doc_types

group_totals = {}
for label, count in data_rows(table(["그룹", "건수"])):
    if label == "합계":
        assert int(count) == TOTAL
    else:
        group_totals[next(g for g in GROUPS if g in label.lower())] = int(count)
assert group_totals == EXPECTED_GROUPS, group_totals
assert sum(group_totals.values()) == TOTAL

xml_rules = Counter(e.get("rule") for e in root)
seen, group_sums, reclassified = set(), Counter(), 0
for rule, total, _default, *rest in data_rows(
        table(["규칙", "총계", "기본", *GROUPS, "재분류"])):
    if rule == "합계":
        assert int(total) == TOTAL
        assert list(map(int, rest[:6])) == [EXPECTED_GROUPS[g] for g in GROUPS]
        assert int(rest[6]) == RECLASSIFIED
        continue
    counts = dict(zip(GROUPS, map(int, rest[:6])))
    assert rule not in seen, rule
    seen.add(rule)
    assert int(total) == xml_rules[rule], (rule, total, xml_rules[rule])
    assert sum(counts.values()) == int(total), rule
    group_sums.update(counts)
    reclassified += int(rest[6])
assert seen == set(xml_rules), seen ^ set(xml_rules)
assert sum(xml_rules.values()) == TOTAL
assert dict(group_sums) == EXPECTED_GROUPS, group_sums
assert reclassified == RECLASSIFIED, reclassified

index = data_rows(table(["규칙", "위치·멤버"]))
assert len(index) == 84, len(index)
keys = []
for rule, location in index:
    path, sep, member = location.rpartition(" — ")
    assert sep and path and member, location
    keys.append((rule, path, member))
assert len(set(keys)) == len(keys), "duplicate stable keys"
xml_keys = Counter((e.get("rule"), e.get("path"), e.get("member"))
                   for e in root if e.get("path") and e.get("member"))
assert all(xml_keys[key] == 1 for key in keys), \
    [key for key in keys if xml_keys[key] != 1]
print("OK: registry 624/15/3=642, rule/group/reclassification arithmetic, 84 stable keys")
PY
```

## 운영 규칙과 재검토

### 담당자와 만료 처리

- 담당자는 `ppzxc` 한 명이다. 별도 소유자 XML 필드나 위원회, 두 번째 승인 대장을 만들지 않는다. 만료·분류·재검토의 에스컬레이션 경로도 이 담당자와 기존 CI 실패로 단순하게 유지한다.
- 모든 개별 예외는 기존 `reviewBy`를 hard deadline으로 유지한다. `reviewBy`가 지나면 `verifyPolicyRegistry`가 `check`를 실패시키고, 담당자는 사유를 재승인하거나 예외를 제거한다. 날짜를 일괄 연장하지 않는다.

### 카테고리별 재검토 조건

분기별 정기 검토는 모든 그룹에 적용하지 않는다. 도구·프레임워크 생명주기만 분기별로 보고, 나머지 그룹은 아래 관련 변경 사건이 발생할 때 재검토한다.

| 그룹 | 재검토 조건 |
| --- | --- |
| 도구·프레임워크 생명주기 | 분기별 정기 검토와 PMD·SpotBugs·Error Prone 등 관련 도구 업그레이드 시 |
| API·프로토콜 계약 | 호환성을 깨는 API·규격 변경을 결정할 때 |
| 언어·런타임 기준선 | ADR-0001의 재검토 조건이 발생할 때. 이 문서는 Java 11 이상 상향을 제안하거나 승인하지 않는다. |
| 아키텍처·자원 소유권 | 관련 ADR이나 모듈 경계가 바뀔 때 |
| 프로젝트 정책 충돌 | 주석 금지 등 해당 저장소 정책이 바뀔 때 |
| 개별 판단 필요 | 첫 정기 검토에서 함께 보고, 이후 관련 국소 설계·테스트 구조가 바뀔 때 |

### 첫 정기 검토와 결과 기록

첫 정기 검토는 **2027-03-31**까지 끝낸다. 이 날짜는 642개 레지스트리 레코드 중 가장 이른 `reviewBy` 만료일이며, 그날 만료되는 71건을 CI가 막히기 전에 재승인하거나 제거하기 위한 것이다. 이후 도구·프레임워크 생명주기 정기 검토는 **2027-06-30**, **2027-09-30**, **2027-12-31**에 하고, 그 뒤에도 같은 분기 월말 주기를 유지한다.

정기 검토 결과는 GitHub 이슈에 남긴다. 상시 문서의 이력표에는 검토일과 결과 이슈 링크만 추가하고, 사유·승인·후속 조치의 상세를 복사하지 않는다. 정기 검토마다 ADR을 만들지 않는다. 실제 아키텍처 결정을 바꿀 때만 새 ADR을 작성하거나 기존 ADR을 갱신한다.

### 전역 설정 만료 처리

전역 설정의 재검토일은 642개 레지스트리의 `reviewBy` 및 첫 정기 검토와 별개로, 담당자 `ppzxc`가 만료 전에 각 설정 파일에서 직접 처리한다. 첫 정기 검토일 2027-03-31이 모든 전역 설정 재검토보다 앞선다는 의미가 아니다.

- 컴파일러 경고 전역 허용 네 건은 빌드 로직이 `CompilerWarningException`의 `reviewBy` 2027-02-23을 UTC 날짜로 검사한다. 날짜가 지나면 예외가 자동으로 무효가 되어 해당 javac 진단이 다시 `compileJava`를 실패시키므로, 첫 정기 검토보다 빠른 이 만료는 담당자가 그전에 빌드 로직에서 재승인하거나 예외를 제거해 처리한다.
- Error Prone `Varifier`·`TraditionalJavadocToMarkdown`·`BooleanParameter`(#512)의 2027-02-23도 첫 정기 검토보다 빠르다. 이 날짜는 `checks.cfg` 주석의 재검토일이며 XML `reviewBy`나 컴파일러 예외와 달리 CI가 만료를 강제하지 않으므로, 담당자가 만료 전에 설정 주석과 사유를 직접 재검토해 날짜를 갱신하거나 제외를 해제한다.
- PMD `DoNotUseThreads` 전역 제외의 2027-10-31은 `pmd-java.xml` 설명의 재검토일이다. 이 날짜도 CI가 강제하지 않으며, 담당자가 만료 전에 규칙 세트 설명과 사유를 직접 재검토한다.

### 검토 이력

| 검토일 | 결과 이슈 |
| --- | --- |

아직 완료된 정기 검토가 없으므로 이력 행은 비어 있다. 첫 검토를 실제로 끝낸 뒤에만 날짜와 결과 이슈 링크를 추가한다.

## 관련 이슈

작업 관계는 #543(즉시 실행 가능한 감소) → #555(그 결과 병합) → #544(구조적 제약과 상시 정책) 순이며, #544의 하위 티켓 #556·#557·#558이 이 문서를 완성한다.

- [#543](https://github.com/ppzxc/strand/issues/543): 즉시 실행 가능한 예외 감소 작업.
- [#555](https://github.com/ppzxc/strand/pull/555): #543의 실행 결과를 병합한 PR. 일반 `<entry>`는 733개에서 624개로 순감 109개였다(제거 156건, 복원·조정 47건). 이 순감에는 테스트 규칙 전역 제외로 사라진 억제가 포함되므로 109건이 모두 개별 예외 제거 실적은 아니다. 이 수치는 #543의 결과이며, 이 문서의 전체 642개와 구분한다.
- [#544](https://github.com/ppzxc/strand/issues/544): 실행 항목이 아닌 구조적 제약과 상시 정책을 다루는 상위 스펙.
- [#556](https://github.com/ppzxc/strand/issues/556): 이 기준선과 정책 문서 골격을 만든 티켓.
- [#557](https://github.com/ppzxc/strand/issues/557): 642개 전체의 사유 기반 분류와 ADR 제약 연결을 추가한 티켓.
- [#558](https://github.com/ppzxc/strand/issues/558): 담당자·카테고리별 재검토 운영 규칙과 검토 이력표를 추가한 티켓.
