package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.HELLO;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.HELLO_ACK;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

final class EndedEndpoints {

    private EndedEndpoints() {}

    static Map<String, Endpoint> endedClients() {
        final Map<String, Endpoint> ended = new LinkedHashMap<>();
        final Endpoint beforeHello = Endpoint.client(EndpointConfig.defaults());
        beforeHello.disconnect();
        ended.put("연결 직후 끊김", beforeHello);
        final Endpoint beforeAuth = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(beforeAuth, EndpointEndedConnectionFixture.bytes(HELLO));
        Drive.receive(beforeAuth, EndpointEndedConnectionFixture.bytes(HELLO_ACK));
        beforeAuth.disconnect();
        ended.put("AUTH 관문 전 끊김", beforeAuth);
        final Endpoint disconnected = EndpointEndedConnectionFixture.openClient();
        disconnected.disconnect();
        ended.put("열림에서 끊김", disconnected);
        final Endpoint errorClosed = EndpointEndedConnectionFixture.openClient();
        errorClosed.close(ErrorCode.PROTOCOL_ERROR);
        ended.put("오류 CLOSE로 닫음", errorClosed);
        final Endpoint normallyClosed = EndpointEndedConnectionFixture.openClient();
        normallyClosed.close(ErrorCode.NO_ERROR);
        ended.put("NO_ERROR CLOSE로 닫음", normallyClosed);
        final Endpoint badFrame = EndpointEndedConnectionFixture.openClient();
        Drive.receive(badFrame, EndpointEndedConnectionFixture.bytes("0000000f0004" + "00000000000000000000000000"));
        ended.put("연결 오류로 닫음", badFrame);
        return ended;
    }

    static Map<String, Endpoint> endedServers() {
        final Map<String, Endpoint> ended = new LinkedHashMap<>();
        final EndpointConfig timed =
                EndpointConfig.defaults().ackTimeoutMs(1000).authTimeoutMs(1000);
        final Endpoint awaitingAuth = EndpointEndedConnectionFixture.serverAwaitingAuth(timed);
        awaitingAuth.disconnect();
        ended.put("서버 AUTH 대기 중 끊김", awaitingAuth);
        final Endpoint authExpiryPending = EndpointEndedConnectionFixture.serverAwaitingAuth(timed);
        authExpiryPending.close(ErrorCode.PROTOCOL_ERROR);
        ended.put("서버 AUTH 대기 중 오류 CLOSE로 닫음", authExpiryPending);
        final EndpointConfig idle = EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint pingOutstanding = EndpointEndedConnectionFixture.openServer(idle);
        Drive.advance(pingOutstanding, 600);
        pingOutstanding.disconnect();
        ended.put("서버 PING 확인 대기 중 끊김", pingOutstanding);
        final Endpoint closedWithPing = EndpointEndedConnectionFixture.openServer(idle);
        Drive.advance(closedWithPing, 600);
        closedWithPing.close(ErrorCode.NO_ERROR);
        ended.put("서버 PING 확인 대기 중 NO_ERROR CLOSE로 닫음", closedWithPing);
        final Endpoint pendingResponse = EndpointEndedConnectionFixture.openServer();
        Drive.receive(pendingResponse, Frames.request(257, 1, new byte[0]));
        pendingResponse.disconnect();
        ended.put("서버 응답 대기 중 끊김", pendingResponse);
        return ended;
    }

    static Map<String, Endpoint> endedEndpoints() {
        final Map<String, Endpoint> ended = new LinkedHashMap<>(endedClients());
        ended.putAll(endedServers());
        ended.values().forEach(EndpointEndedConnectionFixture::settle);
        return ended;
    }

    static void forEachEnded(final Consumer<Endpoint> check) {
        endedEndpoints().forEach((name, endpoint) -> {
            try {
                check.accept(endpoint);
            } catch (AssertionError e) {
                throw new AssertionError(name + ": " + e.getMessage(), e);
            }
        });
    }
}
