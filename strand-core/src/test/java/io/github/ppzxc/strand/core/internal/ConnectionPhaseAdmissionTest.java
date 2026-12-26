package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.APP;
import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.NO_ERROR;
import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.RESERVED;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.Admission;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.ApplicationSend;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ConnectionPhaseAdmissionTest {

    static Stream<Arguments> admissions() {
        final Admission allowed = Admission.ALLOW;
        final Admission connectionError = Admission.CONNECTION_ERROR;
        final Admission[] rejectedAuth = {connectionError, connectionError, connectionError, connectionError};
        return Stream.of(
                Arguments.of(
                        Phase.PEER_HELLO,
                        allowed,
                        connectionError,
                        rejectedAuth,
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(
                        Phase.OWN_HELLO_ACK,
                        connectionError,
                        allowed,
                        rejectedAuth,
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(
                        Phase.AUTH,
                        connectionError,
                        connectionError,
                        new Admission[] {allowed, connectionError, connectionError, allowed},
                        connectionError,
                        connectionError,
                        connectionError),
                Arguments.of(Phase.OPEN, connectionError, connectionError, rejectedAuth, allowed, allowed, allowed));
    }

    static Stream<Phase> establishingPhases() {
        return Stream.of(ConnectionPhaseFixture.establishing());
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closeAndReservedTypesAreNeverGated(final Phase phase) {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ConnectionPhaseFixture.server(phase).admit(FrameType.CLOSE, false))
                .isEqualTo(Admission.ALLOW);
        softly.assertThat(ConnectionPhaseFixture.server(phase).admit(RESERVED, false))
                .isEqualTo(Admission.RESERVED);
        softly.assertThat(ConnectionPhaseFixture.server(phase).admit(0, false)).isEqualTo(Admission.RESERVED);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("admissions")
    void allowedTypesPerPhase(
            final Phase phase,
            final Admission hello,
            final Admission helloAck,
            final Admission[] auth,
            final Admission ping,
            final Admission reset,
            final Admission application) {
        final SoftAssertions softly = new SoftAssertions();
        for (final ConnectionPhase subject :
                new ConnectionPhase[] {ConnectionPhaseFixture.server(phase), ConnectionPhaseFixture.client(phase)}) {
            softly.assertThat(subject.admit(FrameType.HELLO, false)).isEqualTo(hello);
            softly.assertThat(subject.admit(FrameType.HELLO, true)).isEqualTo(helloAck);
            softly.assertThat(subject.admit(FrameType.PING, false)).isEqualTo(ping);
            softly.assertThat(subject.admit(FrameType.PING, true)).isEqualTo(ping);
            softly.assertThat(subject.admit(FrameType.RESET, false)).isEqualTo(reset);
            softly.assertThat(subject.admit(APP, false)).isEqualTo(application);
            softly.assertThat(subject.admit(APP + 5, false)).isEqualTo(application);
        }
        softly.assertThat(ConnectionPhaseFixture.server(phase).admit(FrameType.AUTH, false))
                .isEqualTo(auth[0]);
        softly.assertThat(ConnectionPhaseFixture.server(phase).admit(FrameType.AUTH, true))
                .isEqualTo(auth[1]);
        softly.assertThat(ConnectionPhaseFixture.client(phase).admit(FrameType.AUTH, false))
                .isEqualTo(auth[2]);
        softly.assertThat(ConnectionPhaseFixture.client(phase).admit(FrameType.AUTH, true))
                .isEqualTo(auth[3]);
        softly.assertAll();
    }

    @Test
    void authDirectionDependsOnRole() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(ConnectionPhaseFixture.server(Phase.AUTH).admit(FrameType.AUTH, false))
                .isEqualTo(Admission.ALLOW);
        softly.assertThat(ConnectionPhaseFixture.server(Phase.AUTH).admit(FrameType.AUTH, true))
                .isEqualTo(Admission.CONNECTION_ERROR);
        softly.assertThat(ConnectionPhaseFixture.client(Phase.AUTH).admit(FrameType.AUTH, true))
                .isEqualTo(Admission.ALLOW);
        softly.assertThat(ConnectionPhaseFixture.client(Phase.AUTH).admit(FrameType.AUTH, false))
                .isEqualTo(Admission.CONNECTION_ERROR);
        softly.assertAll();
    }

    @Test
    void preEstablishedPhasesAdmitNothingElse() {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : new Phase[] {Phase.PREFACE, Phase.FIRST_FRAME}) {
            final ConnectionPhase subject = ConnectionPhaseFixture.server(phase);
            softly.assertThat(subject.admit(FrameType.HELLO, false)).isEqualTo(Admission.CONNECTION_ERROR);
            softly.assertThat(subject.admit(FrameType.PING, false)).isEqualTo(Admission.CONNECTION_ERROR);
            softly.assertThat(subject.admit(APP, false)).isEqualTo(Admission.CONNECTION_ERROR);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closingKeepsAdmittingFramesByEstablishment(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase open = ConnectionPhaseFixture.server(established);
        final ConnectionPhase closing = ConnectionPhaseFixture.closing(established);
        for (final int type : new int[] {FrameType.HELLO, FrameType.AUTH, FrameType.PING, FrameType.RESET, APP}) {
            for (final boolean ack : ConnectionPhaseFixture.ackFlags()) {
                softly.assertThat(closing.admit(type, ack)).isEqualTo(open.admit(type, ack));
            }
        }
        softly.assertThat(closing.applicationSend()).isEqualTo(open.applicationSend());
        softly.assertThat(closing.mayIdlePing()).isEqualTo(open.mayIdlePing());
        softly.assertThat(closing.admit(FrameType.CLOSE, false)).isEqualTo(Admission.ALLOW);
        softly.assertThat(closing.admit(RESERVED, false)).isEqualTo(Admission.RESERVED);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void endedConnectionSendsNothing(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = ConnectionPhaseFixture.ended(established);
        softly.assertThat(subject.mayIdlePing()).isFalse();
        softly.assertThat(subject.applicationSend()).isEqualTo(ApplicationSend.REFUSE);
        for (final int type :
                new int[] {FrameType.CLOSE, FrameType.HELLO, FrameType.AUTH, FrameType.PING, FrameType.RESET, APP}) {
            softly.assertThatThrownBy(() -> subject.admit(type, false)).isInstanceOf(IllegalStateException.class);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closeExchangeIsPossibleInEveryEstablishingPhase(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        for (final ConnectionPhase subject : ConnectionPhaseFixture.subjectsFor(established)) {
            subject.closeReceived(NO_ERROR, "");
            softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSING);
            softly.assertThat(subject.closeExchanged()).isTrue();
        }
        softly.assertAll();
    }
}
