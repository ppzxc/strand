package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointEndedConnectionTest {

    private static final String HELLO = "0000001000010000000000000000000000000000";
    private static final String HELLO_ACK = "0000001000010100000000000000000000000000";
    private static final String AUTH_ACK = "0000001000050100000000000000000000000000";
    private static final String AUTH_ANONYMOUS = "0000001a0005000000000000000000000000000009414e4f4e594d4f5553";
    private static final String PREFACE = "c0de535452300000";
    private static final byte[] PING_PAYLOAD = {1, 2, 3, 4, 5, 6, 7, 8};

    private static byte[] bytes(final String hex) {
        return EndpointTest.bytes(hex);
    }

    private static Endpoint openClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.receive(client, bytes(HELLO));
        Drive.receive(client, bytes(HELLO_ACK));
        Drive.receive(client, bytes(AUTH_ACK));
        return client;
    }

    private static Endpoint serverAwaitingAuth(final EndpointConfig config) {
        final Endpoint server = Drive.server(config);
        Drive.receive(server, bytes(PREFACE));
        Drive.receive(server, bytes(HELLO));
        Drive.receive(server, bytes(HELLO_ACK));
        return server;
    }

    private static Endpoint openServer(final EndpointConfig config) {
        final Endpoint server = serverAwaitingAuth(config);
        Drive.receive(server, bytes(AUTH_ANONYMOUS));
        return server;
    }

    private static Endpoint openServer() {
        return openServer(EndpointConfig.defaults());
    }

    private static void receiveUnit(final Endpoint endpoint, final byte[] unit) {
        endpoint.receiveUnit(unit, 0, unit.length, EndpointDriver.ROOMY);
    }

    private static Endpoint openUnitInputClient() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        receiveUnit(client, bytes(HELLO));
        receiveUnit(client, bytes(HELLO_ACK));
        receiveUnit(client, bytes(AUTH_ACK));
        return client;
    }

    @CanIgnoreReturnValue
    private static Endpoint settle(final Endpoint endpoint) {
        Drive.drainMessages(endpoint);
        Drive.drainEvents(endpoint);
        return endpoint;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The ordered endpoint map is a local fixture for one lifecycle assertion.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static Map<String, Endpoint> endedClients() {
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
    private static Map<String, Endpoint> endedServers() {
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
    private static Map<String, Endpoint> endedEndpoints() {
        final Map<String, Endpoint> ended = new LinkedHashMap<>(endedClients());
        ended.putAll(endedServers());
        ended.values().forEach(EndpointEndedConnectionTest::settle);
        return ended;
    }

    private static void forEachEnded(final Consumer<Endpoint> check) {
        endedEndpoints().forEach((name, endpoint) -> {
            try {
                check.accept(endpoint);
            } catch (AssertionError e) {
                throw new AssertionError(name + ": " + e.getMessage(), e);
            }
        });
    }

    private static void assertSilent(final Endpoint endpoint) {
        assertThat(Drive.drainMessages(endpoint)).isEmpty();
        assertThat(Drive.drainEvents(endpoint)).isEmpty();
    }

    @Test
    void receivedBytesAreIgnored() {
        forEachEnded(endpoint -> {
            Drive.receive(endpoint, bytes(PREFACE));
            Drive.receive(endpoint, bytes("0000000f0004"));
            Drive.receive(endpoint, bytes("ffffffff"));
            Drive.receive(
                    endpoint, bytes("0000001c00030000000000000000000000000000" + "00000001" + "0000000000000000"));
            assertSilent(endpoint);
        });
    }

    @Test
    void receivedUnitInputsAreIgnored() {
        final Endpoint ended = settle(openUnitInputClient());
        ended.disconnect();
        settle(ended);

        ended.receiveUnsupportedInput(EndpointDriver.ROOMY);
        receiveUnit(ended, new byte[] {1});
        receiveUnit(ended, bytes(PREFACE));

        assertSilent(ended);
    }

    @Test
    void clockAdvanceIsIgnored() {
        forEachEnded(endpoint -> {
            Drive.advance(endpoint, 1_000_000);
            Drive.advance(endpoint, 1_000_000);
            assertSilent(endpoint);
        });
    }

    @Test
    void requestFailsLocallyWithAnUnavailableResultAndUsesATicket() {
        forEachEnded(endpoint -> {
            final long first = endpoint.request(257, new byte[] {1});
            final long second = endpoint.request(257, new byte[0], 100);

            assertThat(second).isEqualTo(first + 1);
            assertThat(Drive.drainMessages(endpoint)).isEmpty();
            final List<Event> events = Drive.drainEvents(endpoint);
            assertThat(events).hasSize(2);
            for (final Event event : events) {
                assertThat(event.kind()).isEqualTo(Event.Kind.RESULT);
                assertThat(event.streamId()).isZero();
                assertThat(event.status()).isEqualTo(Status.UNAVAILABLE);
                assertThat(event.certainty()).contains(Certainty.NOT_PROCESSED);
            }
            assertThat(endpoint.requestState(first)).isNull();
            assertThat(endpoint.openStreamCount()).isZero();
        });
    }

    @Test
    void requestTooLargeForThePeerStillFailsLocallyOnAnEndedConnection() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint ended = settle(openClient());
        ended.disconnect();
        settle(ended);

        ended.request(257, new byte[20_000]);

        softly.assertThat(Drive.drainMessages(ended)).isEmpty();
        softly.assertThat(Drive.drainEvents(ended)).hasSize(1);
        softly.assertAll();
    }

    @Test
    void cancellationsAreIgnored() {
        forEachEnded(endpoint -> {
            endpoint.cancelRequest(0);
            endpoint.cancelRequest(5);
            endpoint.cancel(1);
            endpoint.cancel(99);
            assertSilent(endpoint);
        });
    }

    @Test
    void requestsPendingBeforeTheEndAreNotCancelledAgain() {
        final Endpoint client = openClient();
        final long numbered = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        Drive.drainEvents(client);
        client.disconnect();
        Drive.drainEvents(client);

        client.cancelRequest(numbered);
        client.cancel(1);

        assertSilent(client);
    }

    @Test
    void respondingToAPeerRequestIsIgnored() {
        final Endpoint server = openServer();
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        settle(server);
        server.disconnect();
        settle(server);

        server.respond(1, 0, new byte[] {1});
        server.respond(3, 0, new byte[0]);

        assertSilent(server);
    }

    @Test
    void pingIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.ping(PING_PAYLOAD);
            Drive.advance(endpoint, 1_000_000);
            assertSilent(endpoint);
        });
    }

    @Test
    void closeIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.close(ErrorCode.NO_ERROR);
            endpoint.close(ErrorCode.PROTOCOL_ERROR);
            assertSilent(endpoint);
        });
    }

    @Test
    void disconnectIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.disconnect();
            assertSilent(endpoint);
        });
    }

    @Test
    void abortClosingIsIgnored() {
        forEachEnded(endpoint -> {
            endpoint.abortClosing();
            assertSilent(endpoint);
        });
    }

    @Test
    void anEndedConnectionStaysEndedAfterEveryCallTogether() {
        final List<Endpoint> ended = new ArrayList<>(endedEndpoints().values());
        for (final Endpoint endpoint : ended) {
            endpoint.request(257, new byte[0]);
            Drive.drainEvents(endpoint);
            endpoint.close(ErrorCode.NO_ERROR);
            endpoint.abortClosing();
            endpoint.disconnect();
            assertSilent(endpoint);
        }
    }

    private static Endpoint serverEndedInsideAuthCallback(final AuthAction onCallback) {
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

    @FunctionalInterface
    private interface AuthAction {
        AuthDecision decide();
    }

    @Test
    void authDecisionAfterTheConnectionEndedInsideTheCallbackQueuesNoFrames() {
        final SoftAssertions softly = new SoftAssertions();
        for (final AuthDecision decision : AuthDecision.values()) {
            final Endpoint server = serverEndedInsideAuthCallback(() -> decision);

            softly.assertThat(Drive.drainMessages(server)).as(decision.name()).isEmpty();
            softly.assertThat(Drive.drainEvents(server))
                    .as(decision.name())
                    .extracting(Event::kind)
                    .containsExactly(Event.Kind.CLOSED);
        }
        softly.assertAll();
    }

    @Test
    void authenticatorThrowingAfterTheConnectionEndedQueuesNoFramesAndNoSecondClosed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = serverEndedInsideAuthCallback(() -> {
            throw new IllegalStateException("late");
        });

        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void closingInsideTheAuthCallbackEndsTheConnectionSoNoAuthAckFollowsTheClose() {
        final SoftAssertions softly = new SoftAssertions();

        for (final int code : new int[] {ErrorCode.NO_ERROR, ErrorCode.PROTOCOL_ERROR}) {
            final AtomicReference<Endpoint> self = new AtomicReference<>();
            final Endpoint server = Drive.server(EndpointConfig.defaults(), (mechanism, credentials) -> {
                self.get().close(code);
                return AuthDecision.PASS;
            });
            self.set(server);
            Drive.receive(server, bytes(PREFACE));
            Drive.receive(server, bytes(HELLO));
            Drive.receive(server, bytes(HELLO_ACK));
            Drive.drainMessages(server);
            Drive.drainEvents(server);

            Drive.receive(server, bytes(AUTH_ANONYMOUS));

            softly.assertThat(Drive.drainMessages(server)).as("code " + code).hasSize(1);
            softly.assertThat(Drive.drainEvents(server)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        }
        softly.assertAll();
    }

    @Test
    void endingClearsAWrittenRequestFromTheLedger() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = settle(openClient());
        final long written = client.request(257, new byte[0]);
        Drive.drainMessages(client);
        softly.assertThat(client.openStreamCount()).isEqualTo(1);
        softly.assertThat(client.requestState(written)).isNotNull();
        client.disconnect();
        settle(client);

        softly.assertThat(client.openStreamCount()).isZero();
        softly.assertThat(client.requestState(written)).isNull();

        client.cancel(1);
        client.cancelRequest(written);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void endingClearsAnUnwrittenRequestFromTheLedger() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = settle(openClient());
        final long numbered = client.request(257, new byte[0]);
        softly.assertThat(client.openStreamCount()).isEqualTo(1);
        softly.assertThat(client.requestState(numbered)).isNotNull();
        client.disconnect();
        settle(client);

        softly.assertThat(client.openStreamCount()).isZero();
        softly.assertThat(client.requestState(numbered)).isNull();
        client.cancelRequest(numbered);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void endingClearsThePeerPendingStreamsWithoutRefusingThem() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = settle(openServer());
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.receive(server, Frames.request(257, 3, new byte[0]));
        Drive.drainEvents(server);
        Drive.receive(server, Frames.request(257, 5, new byte[0]));

        server.respond(1, 0, new byte[] {1});
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        server.disconnect();
        softly.assertThat(Drive.drainMessages(server)).isEmpty();

        softly.assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.REQUEST_RECEIVED, Event.Kind.CLOSED);

        server.respond(3, 0, new byte[0]);
        server.respond(5, 0, new byte[0]);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }
}
