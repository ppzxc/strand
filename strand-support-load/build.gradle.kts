import org.gradle.api.tasks.testing.Test

plugins {
  id("strand.load-conventions")
}

// netty 서버 전송 측정은 -PnettyVersion=<버전> --update-locks 'io.netty:*'로 지원 릴리스를 바꾼다(다른 내부 모듈과 같은 방식).
val nettyVersion = providers.gradleProperty("nettyVersion")

dependencies {
  testImplementation(libs.archunit)
  implementation(project(":strand-nio"))
  implementation(project(":strand-netty"))
  implementation("io.netty:netty-transport:${nettyVersion.get()}")
  // WebSocket 전송(Transport.webSocket)은 앱이 netty-codec-http를 제공해야 쓸 수 있다.
  implementation("io.netty:netty-codec-http:${nettyVersion.get()}")
  implementation(libs.hdrhistogram)
  implementation(libs.gson)
  // 공개 API의 @SuppressFBWarnings를 읽을 때 javac classfile 경고가 나지 않게 컴파일 전용 annotation을 제공한다.
  compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.5")
}

application {
  mainClass = "io.github.ppzxc.strand.support.load.LoadCli"
}

tasks.withType<Test>().configureEach {
  // 하네스가 자식 프로세스를 띄울 때 테스트 JVM의 클래스 경로를 그대로 쓴다.
  jvmArgs("-Xmx512m")
}
