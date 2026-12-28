# Strand

English | [한국어](README.ko.md)

[![Maven Central](https://img.shields.io/maven-central/v/io.github.ppzxc/strand-nio)](https://central.sonatype.com/artifact/io.github.ppzxc/strand-nio)

Strand is a Java library that multiplexes many requests and responses over one long-lived connection between servers. It processes the requests on each connection concurrently and communicates over TCP or WebSocket.

## Java support

The library modules support Java 8 and later.

## Installation

Strand is published to Maven Central under the group `io.github.ppzxc`. Choose one transport module. It brings in `strand-core` and `strand-api`.

Gradle:

```kotlin
dependencies {
  // TCP, TLS
  implementation("io.github.ppzxc:strand-nio:0.2.0")

  // Or: TCP, WebSocket. The application provides Netty.
  implementation("io.github.ppzxc:strand-netty:0.2.0")
  implementation("io.netty:netty-transport:4.1.141.Final")
  // WebSocket only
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

For the Netty transport, use `strand-netty` as the `artifactId`. WebSocket also needs `io.netty:netty-codec-http` in the same version as `netty-transport`.

## Transports and guides

| Module | Transports | Guide |
| --- | --- | --- |
| `strand-nio` | TCP, TLS | [NIO guide](strand-nio/README.md) (Korean) |
| `strand-netty` | TCP, WebSocket | [Netty guide](strand-netty/README.md) (Korean) |

See the Netty guide for its dependencies and how to select a transport. Runnable examples are in [`strand-support-examples`](strand-support-examples/src/main/java/io/github/ppzxc/strand/support/examples/).

## Build verification

Run `./gradlew check` on JDK 25. PMD owns the `final` modifier style. The opposing Error Prone advice is disabled globally only through the allowlist in [`checks.cfg`](config/errorprone/checks.cfg), which records approvals and review dates. Repository policy forbids comments and Javadoc in Java code (`CommentContent` in [`java-style-ruleset.xml`](config/pmd/java-style-ruleset.xml) and [`checkJavaComments`](build-logic/src/main/kotlin/strand.java-style.gradle.kts)). The published `javadoc` JARs therefore contain only public API signatures, without documentation comments. `./gradlew verifyPublication` publishes the artifacts to a temporary repository, resolves them through both the POM and Gradle metadata, and runs them on the classpath and the module path.

## Repository documents

- [AGENTS.md](AGENTS.md): working rules for agents
- [GLOSSARY.md](GLOSSARY.md): domain terms (Korean)
- [SECURITY.md](SECURITY.md): how to report a vulnerability
- [docs/adr/](docs/adr/): architecture decision records (Korean)
- [docs/agents/](docs/agents/): issue tracker, triage label, and domain document rules
