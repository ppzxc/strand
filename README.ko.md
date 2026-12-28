# Strand

[English](README.md) | 한국어

[![Maven Central](https://img.shields.io/maven-central/v/io.github.ppzxc/strand-nio)](https://central.sonatype.com/artifact/io.github.ppzxc/strand-nio)

Strand는 서버 간 장기 연결에서 여러 요청과 응답을 한 연결로 다중화하는 Java 라이브러리입니다. 연결별로 요청을 동시에 처리하고, TCP 또는 WebSocket을 통해 통신합니다.

## Java 지원

라이브러리 모듈은 Java 8 이상을 지원합니다.

## 설치

Strand는 Maven Central에 `io.github.ppzxc` 그룹으로 배포합니다. 전송 모듈 하나를 고르세요. `strand-core`와 `strand-api`는 함께 따라옵니다.

Gradle:

```kotlin
dependencies {
  // TCP, TLS
  implementation("io.github.ppzxc:strand-nio:0.2.0")

  // 또는 TCP, WebSocket. Netty는 앱이 제공합니다.
  implementation("io.github.ppzxc:strand-netty:0.2.0")
  implementation("io.netty:netty-transport:4.1.141.Final")
  // WebSocket을 쓸 때만
  implementation("io.netty:netty-codec-http:4.1.141.Final")
}
```

Maven:

```xml
<dependency>
  <groupId>io.github.ppzxc</groupId>
  <artifactId>strand-nio</artifactId>
  <version>0.2.0</version>
</dependency>
```

Netty 전송을 쓰려면 `artifactId`를 `strand-netty`로 바꾸세요. WebSocket에는 `netty-transport`와 같은 버전의 `io.netty:netty-codec-http`도 필요합니다.

## 전송과 사용 안내

| 모듈 | 지원 전송 | 사용 안내 |
| --- | --- | --- |
| `strand-nio` | TCP, TLS | [NIO 안내](strand-nio/README.md) |
| `strand-netty` | TCP, WebSocket | [Netty 안내](strand-netty/README.md) |

Netty 모듈의 의존성 및 전송 선택 방법은 Netty 안내를 참고하세요. 실행 가능한 예제는 [`strand-support-examples`](strand-support-examples/src/main/java/io/github/ppzxc/strand/support/examples/)에서 볼 수 있습니다.

## 빌드 검증

JDK 25에서 `./gradlew check`를 실행합니다. PMD가 `final` 수정자 스타일을 소유하며, Error Prone의 반대 조언은 [`checks.cfg`](config/errorprone/checks.cfg)의 승인·검토일이 있는 허용 목록으로만 전역 비활성화합니다. 저장소 정책상 Java 코드의 주석과 Javadoc을 금지합니다([`java-style-ruleset.xml`](config/pmd/java-style-ruleset.xml)의 `CommentContent`, [`checkJavaComments`](build-logic/src/main/kotlin/strand.java-style.gradle.kts)). 발행되는 `javadoc` JAR에는 문서 주석 없이 공개 API 시그니처만 포함됩니다. `./gradlew verifyPublication`은 임시 저장소에 발행한 산출물을 POM과 Gradle 메타데이터로 해석하고 classpath와 modulepath에서 실행합니다.

## 저장소 문서

- [AGENTS.md](AGENTS.md): 에이전트 작업 규칙
- [GLOSSARY.md](GLOSSARY.md): 도메인 용어
- [SECURITY.ko.md](SECURITY.ko.md): 취약점 신고 방법
- [docs/adr/](docs/adr/): 아키텍처 결정 기록
- [docs/agents/](docs/agents/): 이슈 트래커, triage 라벨, 도메인 문서 규칙
