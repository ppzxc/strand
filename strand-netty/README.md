# strand-netty

`strand-core`를 Netty 채널 위에서 구동하는 전송 모듈이다. TCP와 WebSocket을 모두 지원한다(규격 1.2절). WebSocket을 지원하는 공식 전송 모듈은 이 모듈뿐이다([ADR 0007](../docs/adr/0007-WebSocket은-strand-netty만-지원한다.md)).

## 의존성

Netty는 앱이 제공한다. 이 모듈은 Netty를 컴파일에만 쓰고 런타임 의존성으로 가져오지 않는다.

| 쓰는 전송 | 앱이 제공할 Netty 모듈 |
| --- | --- |
| TCP | `netty-transport` |
| WebSocket | `netty-transport`와 `netty-codec-http` (같은 Netty 버전) |

TCP만 쓰면 `netty-codec-http`가 클래스패스에 없어도 동작한다. WebSocket을 고른 `listen`·`connect`·`connectAttempt` 호출은 코덱이 없으면 `IllegalStateException`으로 곧바로 실패한다. 지원하는 Netty 하한은 4.1.141.Final이다. CI는 하한 버전으로 컴파일한 모듈을 4.1.142.Final과 4.2.22.Final에서도 테스트한다. 같은 검증은 `./gradlew :strand-netty:test :strand-netty:testWithoutCodec -PtestNettyVersion=4.2.22.Final`로 실행한다. 다른 버전은 `gradle/verification-metadata.xml`에 체크섬을 먼저 추가해야 한다.

## 정적 분석 annotation

공개 API의 일부 SpotBugs 억제는 소스의 `@SuppressFBWarnings`로 관리한다. 이 모듈의 jar를 컴파일할 때 `spotbugs-annotations`가 컴파일 클래스패스에 없으면 `-Xlint:classfile` 또는 `-Xlint:all`에서 classfile 경고가 발생할 수 있다. 이 경고를 오류로 처리하는 빌드는 컴파일 전용 의존성으로 `com.github.spotbugs:spotbugs-annotations:4.10.5`를 추가하거나 `-Xlint:-classfile`을 사용한다. 런타임 의존성으로는 필요 없다.

## 전송 고르기

`listen`·`connect`·`connectAttempt`에 전송 값 `Transport`를 넘긴다. 인자가 없는 호출은 `Transport.tcp()`와 같다. 나머지 API(핸들러, 인증, 자원 한도, 종료)는 전송과 무관하다.

```java
// 서버: listener마다 전송 하나. TCP와 WebSocket을 함께 받으려면 포트를 달리해 두 번 부른다.
Listener tcp = server.listen(new InetSocketAddress(7000), Transport.tcp()).get();
Listener ws = server.listen(new InetSocketAddress(8000), Transport.webSocket("/strand")).get();

// 클라이언트
NettyStrandConnection connection =
        client.connect(new InetSocketAddress("example.com", 8000), Transport.webSocket("/strand")).get();
```

같은 포트에서 두 전송을 함께 받는 포트 공유는 지원하지 않는다. 코드는 `strand-support-examples`의 `NettyWebSocketExample`을 본다.

## 이벤트 루프와 실행기

`eventLoopGroup`과 `executor`는 앱이 만들고 소유한다. 클라이언트, 서버, 리스너와 연결을 닫아도 이 모듈은 두 자원을 종료하지 않는다. 연결 채널 하나는 그룹의 EventLoop 하나에 고정되며, core의 연결 상태와 프로토콜 처리는 그 EventLoop에서만 실행된다. 다른 스레드에서 들어온 연결 명령은 해당 EventLoop에 예약한다.

`executor`는 인증, 핸들러 팩터리, 핸들러 호출, 알림과 기본 관찰을 실행한다. 이 실행기는 작업을 호출자 스레드에서 바로 실행하면 안 된다. 앱은 연결을 반환하는 작업과 Netty Future 리스너를 짧게 유지하고, 오래 걸리는 업무는 앱 실행기로 넘긴다. `listen`과 `connect`의 Future는 관련 EventLoop에서 완료되며, `NettyResults.toFuture`로 만든 요청 Future와 그 Future에 등록한 리스너도 연결 EventLoop를 따른다. Future 완료는 리스너 실행 성공을 보장하지 않는다.

## 운영 설정

모두 선택 사항이고 TCP와 WebSocket에서 같다. 알림 함수는 앱 실행기에서 부르고, 알림 함수가 던진 예외는 무시한다.

- `ResourceLimits.forConnections(perConnection, connections)`는 연결 하나의 한도에 연결 수를 곱해 전체 한도를 만든다. 연결 한도의 진행 공간은 `ConnectionLimits.Builder.progressBytes(NettyMinimumProgress.of(...))`로 채운다. 준비 중인 연결과 준비 작업의 한도도 연결 수와 같아지므로, 따로 줄이려면 `OwnerLimits`를 직접 만든다.
- `NettyStrandServer.Builder.onAcceptFailure`는 새 연결의 accept가 실패했을 때 원인을 받는다. 대개 파일 디스크립터가 모자란다는 뜻이다. `Listener`는 1초 동안 수락을 쉬었다가 스스로 다시 시도하고, 연속 실패는 첫 번만 알리며, accept가 한 번 성공한 뒤의 실패는 다시 알린다. accept가 `IOException`이 아닌 오류(예: `OutOfMemoryError`)로 실패하면 Netty가 리스닝 채널을 닫는다. 이때는 이 알림 대신 `Listener.closed()`가 완료된다.
- `NettyStrandServer.Builder.onConnectionFailure`는 수락한 뒤 준비를 마치지 못한 연결을 받는다. 스레드나 메모리가 모자라 시작하지 못한 연결도 `CONNECTION` 단계로 한 번 전달된다.
- 서버와 클라이언트 Builder의 `onHandlerFailure`는 요청 핸들러가 던진 예외를 그 요청과 함께 받는다. 예외의 내용은 상대에게 가지 않는다.
- `NettySecurity.mutualTls`는 클라이언트 인증서를 반드시 요구하는 서버를 만든다. wss에도 적용된다. 클라이언트에서는 `tls`와 같다. 인증기는 `AuthenticationRequest`의 `peerCertificates()`와 `remoteAddress()`를 읽을 수 있고, 검증된 인증서가 없으면 목록이 비어 있다.
- `NettyStrandClient.Builder.localAddress`는 나가는 연결의 로컬 주소를 정한다. 포트는 보통 0으로 둔다. 포트까지 정하면 그 포트가 풀릴 때까지 다음 연결이 bind에서 실패한다. 실패 원인은 Netty가 감싼 `SocketException`이고 그 안의 원인이 `BindException`이다.
- `IncomingRequest.remainingTime()`은 상대가 보낸 timeout에서 요청을 받은 뒤 지난 시간을 뺀 값이다. timeout이 없으면 비어 있고, 지났으면 0이다. 하위 호출의 기한으로 쓴다.
- `NettyStrandConnection.lastPingRoundTrip()`은 마지막 PING의 왕복 시간이다. 유휴 연결에 보내는 PING에서만 갱신되므로 바쁜 연결에서는 오래된 값이거나 비어 있다. 로컬 쓰기 대기가 포함될 수 있다. WebSocket Ping은 재지 않는다.
- `CloseNotice.reason()`은 상대가 정한 문자열이다. 1024바이트에서 자르지만 내용은 신뢰할 수 없으므로, 로그에 남길 때 이스케이프하고 판단에 쓰지 않는다.

연결 수락 대기열의 길이는 Netty 기본값을 쓴다. Linux에서는 Netty가 시작할 때 읽은 `net.core.somaxconn`이며, `ss -ltn`의 `Send-Q`에서 확인한다.

TLS로 자주 다시 연결하는 클라이언트는 힙이 연결마다 약 0.4KB씩 늘어 보일 수 있다(JDK 25에서 측정). `SSLContext`에 쌓이는 JDK의 TLS 세션(`sun.security.ssl.SSLSessionImpl`)이며 strand가 잡고 있는 객체가 아니다. 소프트 참조로만 남아 있어 힙이 모자라면 JVM이 회수한다. 누수를 조사할 때는 `-XX:SoftRefLRUPolicyMSPerMB=0`으로 실행해 이 증가를 빼고 본다.

## WebSocket 규칙

- **경로**: `Transport.webSocket(path)`의 경로(생략하면 `/`)와 정확히 일치하는 요청만 업그레이드한다. 경로가 다르거나 WebSocket 업그레이드가 아닌 HTTP 요청은 HTTP 404로 거절하고 연결을 닫는다. `Sec-WebSocket-Key`나 `Sec-WebSocket-Version`이 없는 업그레이드는 HTTP 400으로 거절한다. 질의 문자열은 경로에 들지 않는다.
- **하위 프로토콜**: `strand`로 고정이며 설정으로 열지 않는다. 클라이언트는 `strand`만 제시한다. 서버는 `strand`가 제시되지 않은 업그레이드를 HTTP 400으로 거절하고, 클라이언트는 서버가 `strand`를 선택하지 않고 응답하면 연결 시도를 실패시킨다.
- **Host 헤더**: 클라이언트가 연결 주소에서 만든다.
- **사용자 지정 헤더**: API 게이트웨이가 요구하는 헤더는 `Transport.webSocket("/strand").header("X-Api-Key", key)`로 더한다. 클라이언트는 더한 순서대로 업그레이드 요청에만 싣는다. 같은 이름을 다시 더하면 헤더 줄이 하나 더 생긴다. 핸드셰이크가 정하는 헤더(`Host`, `Upgrade`, `Connection`, `Origin`, `Content-Length`, `Transfer-Encoding`, `Sec-WebSocket-*`)는 더할 수 없고, 헤더가 있는 전송은 `listen`에 쓸 수 없다. TLS를 쓰지 않으면 헤더는 평문으로 나간다. strand 서버는 이 헤더를 읽지 않으므로 연결 인증(AUTH)을 대신하지 못한다.
- **메시지**: 프레임 하나가 바이너리 메시지 하나이고 연결 서문이 첫 메시지다. 받은 텍스트 메시지와 크기가 `4 + length`와 다른 메시지는 연결 오류다. 조각난 메시지는 `max_frame_size`까지 모아 한 메시지로 보며, 한도를 넘는 프레임·누적은 메모리를 쓰기 전에 거절한다.
- **Ping·Pong**: WebSocket Ping에는 Pong으로 답하지만 생존 확인에는 쓰지 않는다. 유휴 PING과 확인 대기는 규격 3.3절·3.4.1절을 따른다.
- **준비**: 준비 기한은 TCP 수락(연결)부터 WebSocket 업그레이드, TLS, HELLO, 인증까지 센다. 업그레이드 실패(경로·하위 프로토콜 거절 포함)는 `PreparationStage.UPGRADE`의 준비 실패로 `onConnectionFailure`·`PreparationFailedException`에 나오고 원인은 `WebSocketUpgradeException`이다.

## 보안(wss)

별도 스킴이나 보안 타입은 없다. `security(NettySecurity.tls(context))`를 쓰면 TLS 위의 WebSocket이다. WebSocket의 TLS 협상은 ALPN 없이 이뤄진다(규격 3.7절: ALPN은 TCP에만 적용된다). 보안을 설정하지 않으면 TCP와 같은 규칙의 설정 오류다.

## 자격 증명 수명

서버가 `AuthenticationResult.accepted(principal, lifetimeSeconds)`로 수명을 주면 라이브러리는 그 값을 클라이언트에 알리고, 수명이 지나면 `CLOSE(NO_ERROR)`를 보낸다(규격 3.3.1절). 수명을 주지 않으면 만료로 닫지 않는다. 수명보다 일찍 만료로 끝내려면 서버 연결의 `expireCredential()`을 호출한다.

만료된 연결은 새 요청을 받지 않고 대기 중인 스트림을 마저 끝낸 뒤 닫힌다. 기다리는 시간에는 제한이 없으므로 응답을 끝내지 않는 핸들러가 있으면 연결이 계속 남는다. 바로 끊어야 하면 `revokeCredential()`이나 `abort()`를 호출한다. 클라이언트는 `credentialLifetime()`으로 받은 수명을 읽어 만료 전에 새 연결로 옮길 수 있다.

## 종료와 Close 상태 코드

`NO_ERROR`로 끝나는 연결은 남은 출력을 다 보낸 뒤 WebSocket Close 1000으로 닫고, CLOSE를 보내는 종료에서는 CLOSE 프레임 송신 뒤에 Close를 보낸다. 오류 종료의 상태 코드는 아래 표다(CLOSE를 보내든 받든 같다). 오류로 끝난 연결에는 1000을 쓰지 않고, Close 사유 문자열은 항상 비운다.

| 종료 원인 | WebSocket 상태 코드 |
| --- | --- |
| `NO_ERROR` | 1000 |
| `PROTOCOL_ERROR` | 1002 |
| `EXCESSIVE_USE`, `UNAUTHENTICATED` | 1008 |
| `INTERNAL_ERROR`, `UNRESPONSIVE` | 1011 |
| CLOSE 없이 닫음(서문 오류, 첫 프레임 오류, CLOSE 뒤의 연결 오류, 텍스트 메시지, 메시지 크기 ≠ 4 + `length`) | 1002 |

상대가 CLOSE 없이 WebSocket을 닫으면 상대의 코드를 그대로 돌려주고 앱에는 노출하지 않는다. 연결은 TCP와 같은 `DISCONNECTED`로 끝난다. 이 표는 이 모듈의 동작이며 규격과 적합성 벡터는 값을 단언하지 않는다(규격 1.2절은 오류 종료의 상태 코드를 정하지 않고 `1000`만 금지한다).
