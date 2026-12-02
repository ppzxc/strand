import net.ltgt.gradle.errorprone.errorprone
import net.ltgt.gradle.nullaway.nullaway

// 전송 모듈. core와 공통 앱 API(strand-api)에만 의존하고 함께 배포한다. 의존성 0 검사는 같은 저장소의 strand-core만 예외로 둔다.
plugins {
  id("strand.library-conventions")
  `java-test-fixtures`
}

// POM description. strand.library-conventions가 발행 POM에 쓴다.
description = "strand: strand-core 규격을 TCP 위에서 주고받는 NIO 전송 구현"

dependencies {
  testCompileOnly(libsCatalog.library("errorprone-annotations"))
  testFixturesCompileOnly(libsCatalog.library("errorprone-annotations"))
  api(project(":strand-core"))
  // 앱 공개 API(NioStrandServer 등)가 공통 요청·결과 타입(strand-api)을 그대로 노출한다.
  api(project(":strand-api"))
  compileOnly(libsCatalog.library("errorprone-annotations"))
  testFixturesApi(project(":strand-core"))
  testFixturesApi("com.github.spotbugs:spotbugs-annotations:4.10.5")
  compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testFixturesCompileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
  testFixturesCompileOnly(libsCatalog.library("jspecify"))
  // Passage 계약 테스트(PassageContract)를 다른 통로 구현이 상속해 쓰게 fixtures로 낸다.
  testFixturesApi(platform(libsCatalog.library("junit-bom")))
  testFixturesApi(libsCatalog.library("junit-jupiter"))
  testFixturesApi(libsCatalog.library("assertj-core"))
}

// 공개 API(builder, 연결·리스너 타입, 최소 진행 공간 조회)가 이미 있지만, 아직 배포한 적 없어 비교할 기준선 jar가 없다.
// 첫 배포를 해서 기준선 jar가 생기면 다시 켠다.
tasks.named("japicmp") {
  enabled = false
}

// test fixtures는 test 코드처럼 NullAway 대상이 아니다.
tasks.named<JavaCompile>("compileTestFixturesJava") {
  options.errorprone.nullaway { disable() }
}

// test fixtures는 발행하지 않는다. java-test-fixtures가 java 컴포넌트에 붙이는 변형을 빼지 않으면 POM과 Gradle module metadata에 fixtures의
// 의존(junit, assertj)이 optional로 새어 나간다.
(components["java"] as AdhocComponentWithVariants).apply {
  withVariantsFromConfiguration(configurations["testFixturesApiElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesRuntimeElements"]) { skip() }
  withVariantsFromConfiguration(configurations["testFixturesSourcesElements"]) { skip() }
}
