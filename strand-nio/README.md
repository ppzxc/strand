# strand-nio

`strand-core`를 JDK NIO 소켓 위에서 구동하는 전송 모듈이다. Java 8 기준이며 외부 의존성이 없다.

## 지원하는 전송

TCP(과 TLS)만 지원한다. **WebSocket은 지원하지 않는다.** 빠뜨린 기능이 아니라 의도한 범위다. Java 8 기준에서는 JDK의 `java.net.http.WebSocket`을 쓸 수 없고, 지원하려면 RFC 6455(핸드셰이크·프레이밍·마스킹·Close)를 직접 구현해야 하기 때문이다. 근거와 대안은 [ADR 0007](../docs/adr/0007-WebSocket은-strand-netty만-지원한다.md)에 있다. WebSocket이 필요하면 `strand-netty`를 쓴다.

## 정적 분석 annotation

공개 API의 일부 SpotBugs 억제는 소스의 `@SuppressFBWarnings`로 관리한다. 이 모듈의 jar를 컴파일할 때 `spotbugs-annotations`가 컴파일 클래스패스에 없으면 `-Xlint:classfile` 또는 `-Xlint:all`에서 classfile 경고가 발생할 수 있다. 이 경고를 오류로 처리하는 빌드는 컴파일 전용 의존성으로 `com.github.spotbugs:spotbugs-annotations:4.10.5`를 추가하거나 `-Xlint:-classfile`을 사용한다. 런타임 의존성으로는 필요 없다.

## 운영 설정

모두 선택 사항이다. 알림 함수는 앱 실행기에서 부르고, 알림 함수가 던진 예외는 무시한다.

- `ResourceLimits.forConnections(perConnection, connections)`는 연결 하나의 한도에 연결 수를 곱해 전체 한도를 만든다. 연결 한도의 진행 공간은 `ConnectionLimits.Builder.progressBytes(NioMinimumProgress.of(...))`로 채운다. 준비 중인 연결과 준비 작업의 한도도 연결 수와 같아지므로, 따로 줄이려면 `OwnerLimits`를 직접 만든다.
- `NioStrandServer.Builder.onAcceptFailure`는 새 연결의 accept가 실패했을 때 원인을 받는다. 대개 파일 디스크립터가 모자란다는 뜻이다. `Listener`는 스스로 다시 시도하고, 연속 실패는 첫 번만 알리며, accept가 한 번 성공한 뒤의 실패는 다시 알린다.
- `NioStrandServer.Builder.onConnectionFailure`는 수락한 뒤 준비를 마치지 못한 연결을 받는다. 스레드나 메모리가 모자라 시작하지 못한 연결도 `CONNECTION` 단계로 한 번 전달된다.
- 서버와 클라이언트 Builder의 `onHandlerFailure`는 요청 핸들러가 던진 예외를 그 요청과 함께 받는다. 예외의 내용은 상대에게 가지 않는다.
- `NioSecurity.mutualTls`는 클라이언트 인증서를 반드시 요구하는 서버를 만든다. 클라이언트에서는 `tls`와 같다. 인증기는 `AuthenticationRequest`의 `peerCertificates()`와 `remoteAddress()`를 읽을 수 있고, 검증된 인증서가 없으면 목록이 비어 있다.
- `NioStrandClient.Builder.localAddress`는 나가는 연결의 로컬 주소를 정한다. 포트는 보통 0으로 둔다. 포트까지 정하면 그 포트가 풀릴 때까지 다음 연결이 bind에서 실패한다.
- `IncomingRequest.remainingTime()`은 상대가 보낸 timeout에서 요청을 받은 뒤 지난 시간을 뺀 값이다. timeout이 없으면 비어 있고, 지났으면 0이다. 하위 호출의 기한으로 쓴다.
- `NioStrandConnection.lastPingRoundTrip()`은 마지막 PING의 왕복 시간이다. 유휴 연결에 보내는 PING에서만 갱신되므로 바쁜 연결에서는 오래된 값이거나 비어 있다. 로컬 쓰기 대기가 포함될 수 있다.
- `CloseNotice.reason()`은 상대가 정한 문자열이다. 1024바이트에서 자르지만 내용은 신뢰할 수 없으므로, 로그에 남길 때 이스케이프하고 판단에 쓰지 않는다.

연결 수락 대기열의 길이는 커널 한도를 그대로 쓴다. Linux에서는 `net.core.somaxconn`이며, `ss -ltn`의 `Send-Q`에서 확인한다.

TLS로 자주 다시 연결하는 클라이언트는 힙이 연결마다 약 0.4KB씩 늘어 보일 수 있다(JDK 25에서 측정). `SSLContext`에 쌓이는 JDK의 TLS 세션(`sun.security.ssl.SSLSessionImpl`)이며 strand가 잡고 있는 객체가 아니다. 소프트 참조로만 남아 있어 힙이 모자라면 JVM이 회수한다. 누수를 조사할 때는 `-XX:SoftRefLRUPolicyMSPerMB=0`으로 실행해 이 증가를 빼고 본다.

## 실행과 순서

클라이언트와 서버는 앱이 준 실행기를 사용자 코드 실행에 사용하며, 실행기를 직접 종료하지 않는다. 실행기는 호출 스레드에서 작업을 바로 실행하지 않아야 한다. 인증 검사, 연결 팩터리, 요청 핸들러와 관찰자 콜백은 연결별로 한 번에 하나씩 제출된 순서대로 실행된다. 콜백이 비동기 작업을 시작해 반환하면 다음 콜백은 그 비동기 작업의 완료를 기다리지 않는다.

실행기로는 `Executors.newFixedThreadPool`처럼 스레드 수가 정해진 풀을 쓴다. 핸들러가 스레드를 붙잡고 기다리면 동시에 기다리는 핸들러 수보다 크게 잡는다. 기다리는 결과의 완료 콜백도 같은 풀에서 돌면, 모든 스레드가 기다리는 순간 아무것도 진행하지 못하기 때문이다. `Executors.newCachedThreadPool`은 쓰지 않는다. 노는 스레드가 없을 때마다 전송 스레드가 새 스레드를 직접 만드는데, 연결은 많고 코어는 적으면 전송 스레드들이 여기에서 오래 멈춘다. 멈춘 연결은 요청도 PING도 처리하지 못해 지연이 초 단위로 늘고, 상대가 `UNRESPONSIVE`로 연결을 끊을 수 있다. 코어 1개에 연결 1,000개로 잰 시험에서 연결의 70% 이상이 이렇게 끊겼고, 16개 고정 풀에서는 하나도 끊기지 않았다(#614).

각 연결에는 전송 스레드가 하나 있다. 연결 상태, core 사건 처리, 통로 읽기와 쓰기는 이 스레드가 소유한다. 앱 스레드에서 호출한 요청·종료 명령은 연결에 전달되어 이 순서 흐름에서 처리된다. 통로의 깨움과 닫기는 다른 스레드에서도 호출할 수 있다.

클라이언트의 연결 성공은 보안 설정, HELLO 교환, 연결 인증과 핸들러 등록이 끝난 뒤에만 완료된다. 서버는 같은 준비가 끝나기 전에 받은 요청을 애플리케이션에 넘기지 않고, 준비가 성공하면 도착한 순서대로 전달한다. 준비에 실패하면 보관한 요청은 연결과 함께 끝난다.

core가 낸 사건은 전송 스레드가 받은 순서대로 처리한다. 응답 결과가 확정되면 해당 요청의 결과를 먼저 보존하고, 연결 종료 알림은 남은 결과와 종료 원인을 보존하고 소켓·TLS 엔진·선택기를 정리한 뒤 완료한다. 핸들러나 관찰자 콜백의 반환은 연결 종료 알림 완료의 전제가 아니다.

출력은 core가 낸 순서대로 통로에 기록한다. 부분 쓰기가 생기면 그 출력이 끝나기 전에 다음 출력과 섞지 않는다. TLS 통로는 평문을 암호문으로 감싼 순서를 그대로 보낸다. core가 연결 종료를 지시하면 남은 출력을 먼저 통로에 넘긴 다음 보내는 쪽을 닫는다. 연결이 끝나면 닫기 전에 전송 계층이 보유한 출력과 본문 바이트 예약을 정리한다.

## 자격 증명 수명

서버가 `AuthenticationResult.accepted(principal, lifetimeSeconds)`로 수명을 주면 라이브러리는 그 값을 클라이언트에 알리고, 수명이 지나면 `CLOSE(NO_ERROR)`를 보낸다(규격 3.3.1절). 수명을 주지 않으면 만료로 닫지 않는다. 수명보다 일찍 만료로 끝내려면 서버 연결의 `expireCredential()`을 호출한다.

만료된 연결은 새 요청을 받지 않고 대기 중인 스트림을 마저 끝낸 뒤 닫힌다. 기다리는 시간에는 제한이 없으므로 응답을 끝내지 않는 핸들러가 있으면 연결이 계속 남는다. 바로 끊어야 하면 `revokeCredential()`이나 `abort()`를 호출한다. 클라이언트는 `credentialLifetime()`으로 받은 수명을 읽어 만료 전에 새 연결로 옮길 수 있다.
