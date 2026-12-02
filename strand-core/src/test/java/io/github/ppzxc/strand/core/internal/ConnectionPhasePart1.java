package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
abstract class ConnectionPhasePart1 extends ConnectionPhasePart0 {

    static ConnectionPhase closing(final Phase established) {
        final ConnectionPhase subject = server(established);
        subject.closeSent(NO_ERROR);
        return subject;
    }

    static ConnectionPhase ended(final Phase established) {
        final ConnectionPhase subject = server(established);
        subject.connectionFailed();
        subject.transportClosed();
        return subject;
    }

    static Stream<Arguments> closeTransitions() {
        final Phase closing = Phase.CLOSING;
        final Phase closed = Phase.CLOSED;

        return Stream.of(
                Arguments.of(CloseEvent.CLOSE_SENT_OK, closing, false),
                Arguments.of(CloseEvent.CLOSE_SENT_ERROR, closing, true),
                Arguments.of(CloseEvent.CLOSE_RECV_OK, closing, false),
                Arguments.of(CloseEvent.CLOSE_RECV_ERROR, closing, true),
                Arguments.of(CloseEvent.CONNECTION_FAILED, closing, true),
                Arguments.of(CloseEvent.DISCONNECTED, Phase.OPEN, true),
                Arguments.of(CloseEvent.PENDING_EMPTY, Phase.OPEN, false),
                Arguments.of(CloseEvent.TRANSPORT_CLOSED, closed, false));
    }

    static Stream<Arguments> secondCloses() {
        return Stream.of(
                Arguments.of(NO_ERROR, NO_ERROR),
                Arguments.of(NO_ERROR, ERROR),
                Arguments.of(ERROR, NO_ERROR),
                Arguments.of(ERROR, ERROR));
    }

    static boolean[] ackFlags() {
        return new boolean[] {false, true};
    }

    @Test
    void serverStartsAtPrefaceAndClientAfterIt() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ConnectionPhase.server().phase()).isEqualTo(Phase.PREFACE);
        softly.assertThat(ConnectionPhase.client().phase()).isEqualTo(Phase.FIRST_FRAME);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transitions")
    void eventAdvancesOnlyFromItsOwnPhase(final Phase from, final Event event, final Phase destination) {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : establishing()) {
            final ConnectionPhase subject = server(phase);
            if (phase == from) {
                apply(event, subject);
                softly.assertThat(subject.phase()).isEqualTo(destination);
            } else {
                softly.assertThatThrownBy(() -> apply(event, subject)).isInstanceOf(IllegalStateException.class);
                softly.assertThat(subject.phase()).isEqualTo(phase);
            }
        }
        softly.assertAll();
    }

    @Test
    void awaitingQueriesFollowThePhase() {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : establishing()) {
            final ConnectionPhase subject = server(phase);
            softly.assertThat(subject.awaitingPreface()).isEqualTo(phase == Phase.PREFACE);
            softly.assertThat(subject.awaitingFirstFrame()).isEqualTo(phase == Phase.FIRST_FRAME);
        }
        softly.assertAll();
    }

    @Override
    boolean isConnectionPhasePart0() {
        return true;
    }

    abstract boolean isConnectionPhasePart1();
}
