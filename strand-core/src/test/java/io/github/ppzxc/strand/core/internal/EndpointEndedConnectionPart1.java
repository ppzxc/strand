package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@NullMarked
abstract class EndpointEndedConnectionPart1 extends EndpointEndedConnectionPart0 {

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The ordered endpoint map is a local fixture for one lifecycle assertion.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, Endpoint> endedClients() {
        final Map<String, Endpoint> ended = new LinkedHashMap<>();
        final Endpoint beforeHello = Endpoint.client(EndpointConfig.defaults());
        beforeHello.disconnect();
        ended.put("연결 직후 끊김", beforeHello);
        final Endpoint beforeAuth = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(beforeAuth, bytes(HELLO));
        Drive.receive(beforeAuth, bytes(HELLO_ACK));
        beforeAuth.disconnect();
        ended.put("AUTH 관문 전 끊김", beforeAuth);
        final Endpoint disconnected = openClient();
        disconnected.disconnect();
        ended.put("열림에서 끊김", disconnected);
        final Endpoint errorClosed = openClient();
        errorClosed.close(ErrorCode.PROTOCOL_ERROR);
        ended.put("오류 CLOSE로 닫음", errorClosed);
        final Endpoint normallyClosed = openClient();
        normallyClosed.close(ErrorCode.NO_ERROR);
        ended.put("NO_ERROR CLOSE로 닫음", normallyClosed);
        final Endpoint badFrame = openClient();
        Drive.receive(badFrame, bytes("0000000f0004" + "00000000000000000000000000"));
        ended.put("연결 오류로 닫음", badFrame);
        return ended;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The ordered endpoint map is a local fixture for one lifecycle assertion.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, Endpoint> endedServers() {
        final Map<String, Endpoint> ended = new LinkedHashMap<>();
        final EndpointConfig timed =
                EndpointConfig.defaults().ackTimeoutMs(1000).authTimeoutMs(1000);
        final Endpoint awaitingAuth = serverAwaitingAuth(timed);
        awaitingAuth.disconnect();
        ended.put("서버 AUTH 대기 중 끊김", awaitingAuth);
        final Endpoint authExpiryPending = serverAwaitingAuth(timed);
        authExpiryPending.close(ErrorCode.PROTOCOL_ERROR);
        ended.put("서버 AUTH 대기 중 오류 CLOSE로 닫음", authExpiryPending);
        final EndpointConfig idle = EndpointConfig.defaults().ackTimeoutMs(1000).idleIntervalMs(500);
        final Endpoint pingOutstanding = openServer(idle);
        Drive.advance(pingOutstanding, 600);
        pingOutstanding.disconnect();
        ended.put("서버 PING 확인 대기 중 끊김", pingOutstanding);
        final Endpoint closedWithPing = openServer(idle);
        Drive.advance(closedWithPing, 600);
        closedWithPing.close(ErrorCode.NO_ERROR);
        ended.put("서버 PING 확인 대기 중 NO_ERROR CLOSE로 닫음", closedWithPing);
        final Endpoint pendingResponse = openServer();
        Drive.receive(pendingResponse, Frames.request(257, 1, new byte[0]));
        pendingResponse.disconnect();
        ended.put("서버 응답 대기 중 끊김", pendingResponse);
        return ended;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The ordered endpoint map is a local fixture for one lifecycle assertion.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, Endpoint> endedEndpoints() {
        final Map<String, Endpoint> ended = new LinkedHashMap<>(endedClients());
        ended.putAll(endedServers());
        ended.values().forEach(EndpointEndedConnectionTest::settle);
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

    static void assertSilent(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(Drive.drainEvents(endpoint)).isEmpty();
    }

    static Endpoint serverEndedInsideAuthCallback(final AuthAction onCallback) {
        final AtomicReference<Endpoint> self = new AtomicReference<>();
        final Endpoint server = Drive.server(EndpointConfig.defaults(), (mechanism, credentials) -> {
            self.get().disconnect();
            return onCallback.decide();
        });
        self.set(server);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        return server;
    }

    static byte[] emptyBody() {
        return new byte[0];
    }

    static AtomicReference<Endpoint> endpointRef() {
        return new AtomicReference<>();
    }

    @Override
    boolean isEndpointEndedConnectionPart0() {
        return true;
    }

    abstract boolean isEndpointEndedConnectionPart1();
}
