package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.AUTH_ANONYMOUS;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.HELLO;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.HELLO_ACK;
import static io.github.ppzxc.strand.core.internal.EndpointEndedConnectionFixture.PREFACE;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointEndedConnectionAuthCallbackTest {

    @FunctionalInterface
    interface AuthAction {
        AuthDecision decide();
    }

    static Endpoint serverEndedInsideAuthCallback(final AuthAction onCallback) {
        final AtomicReference<Endpoint> self = new AtomicReference<>();
        final Endpoint server = Drive.server(EndpointConfig.defaults(), (mechanism, credentials) -> {
            Objects.requireNonNull(self.get()).disconnect();
            return onCallback.decide();
        });
        self.set(server);
        Drive.receive(server, EndpointEndedConnectionFixture.bytes(PREFACE));
        Drive.receive(server, EndpointEndedConnectionFixture.bytes(HELLO));
        Drive.receive(server, EndpointEndedConnectionFixture.bytes(HELLO_ACK));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        Drive.receive(server, EndpointEndedConnectionFixture.bytes(AUTH_ANONYMOUS));
        return server;
    }

    static AtomicReference<Endpoint> endpointRef() {
        return new AtomicReference<>();
    }

    private static AuthDecision failAfterClosure() {
        throw new IllegalStateException("late");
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
        final Endpoint server =
                serverEndedInsideAuthCallback(EndpointEndedConnectionAuthCallbackTest::failAfterClosure);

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
                Objects.requireNonNull(self.get()).close(code);
                return AuthDecision.PASS;
            });
            self.set(server);
            Drive.receive(server, EndpointEndedConnectionFixture.bytes(PREFACE));
            Drive.receive(server, EndpointEndedConnectionFixture.bytes(HELLO));
            Drive.receive(server, EndpointEndedConnectionFixture.bytes(HELLO_ACK));
            Drive.drainMessages(server);
            Drive.drainEvents(server);

            Drive.receive(server, EndpointEndedConnectionFixture.bytes(AUTH_ANONYMOUS));

            softly.assertThat(Drive.drainMessages(server)).as("code " + code).hasSize(1);
            softly.assertThat(Drive.drainEvents(server)).extracting(Event::kind).containsExactly(Event.Kind.CLOSED);
        }
        softly.assertAll();
    }
}
