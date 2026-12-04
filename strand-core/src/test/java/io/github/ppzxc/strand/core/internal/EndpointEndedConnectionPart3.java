package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointEndedConnectionPart3 extends EndpointEndedConnectionPart2 {

    private static AuthDecision failAfterClosure() {
        throw new IllegalStateException("late");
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
            endpoint.request(257, emptyBody());
            Drive.drainEvents(endpoint);
            endpoint.close(ErrorCode.NO_ERROR);
            endpoint.abortClosing();
            endpoint.disconnect();
            assertSilent(endpoint);
        }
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
        final Endpoint server = serverEndedInsideAuthCallback(EndpointEndedConnectionPart3::failAfterClosure);

        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void closingInsideTheAuthCallbackEndsTheConnectionSoNoAuthAckFollowsTheClose() {
        final SoftAssertions softly = new SoftAssertions();

        for (final int code : new int[] {ErrorCode.NO_ERROR, ErrorCode.PROTOCOL_ERROR}) {
            final AtomicReference<Endpoint> self = endpointRef();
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

    @Override
    boolean isEndpointEndedConnectionPart2() {
        return true;
    }

    abstract boolean isEndpointEndedConnectionPart3();
}
