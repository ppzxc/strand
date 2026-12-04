package io.github.ppzxc.strand.core.internal;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.Admission;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.ApplicationSend;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import java.util.Collections;
import java.util.Map;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@NullMarked
abstract class ConnectionPhasePart2 extends ConnectionPhasePart1 {

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closeAndReservedTypesAreNeverGated(final Phase phase) {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(server(phase).admit(FrameType.CLOSE, false)).isEqualTo(Admission.ALLOW);
        softly.assertThat(server(phase).admit(RESERVED, false)).isEqualTo(Admission.RESERVED);
        softly.assertThat(server(phase).admit(0, false)).isEqualTo(Admission.RESERVED);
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
        for (final ConnectionPhase subject : new ConnectionPhase[] {server(phase), client(phase)}) {
            softly.assertThat(subject.admit(FrameType.HELLO, false)).isEqualTo(hello);
            softly.assertThat(subject.admit(FrameType.HELLO, true)).isEqualTo(helloAck);
            softly.assertThat(subject.admit(FrameType.PING, false)).isEqualTo(ping);
            softly.assertThat(subject.admit(FrameType.PING, true)).isEqualTo(ping);
            softly.assertThat(subject.admit(FrameType.RESET, false)).isEqualTo(reset);
            softly.assertThat(subject.admit(APP, false)).isEqualTo(application);
            softly.assertThat(subject.admit(APP + 5, false)).isEqualTo(application);
        }
        softly.assertThat(server(phase).admit(FrameType.AUTH, false)).isEqualTo(auth[0]);
        softly.assertThat(server(phase).admit(FrameType.AUTH, true)).isEqualTo(auth[1]);
        softly.assertThat(client(phase).admit(FrameType.AUTH, false)).isEqualTo(auth[2]);
        softly.assertThat(client(phase).admit(FrameType.AUTH, true)).isEqualTo(auth[3]);
        softly.assertAll();
    }

    @Test
    void authDirectionDependsOnRole() {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(server(Phase.AUTH).admit(FrameType.AUTH, false)).isEqualTo(Admission.ALLOW);
        softly.assertThat(server(Phase.AUTH).admit(FrameType.AUTH, true)).isEqualTo(Admission.CONNECTION_ERROR);
        softly.assertThat(client(Phase.AUTH).admit(FrameType.AUTH, true)).isEqualTo(Admission.ALLOW);
        softly.assertThat(client(Phase.AUTH).admit(FrameType.AUTH, false)).isEqualTo(Admission.CONNECTION_ERROR);
        softly.assertAll();
    }

    @Test
    void preEstablishedPhasesAdmitNothingElse() {
        final SoftAssertions softly = new SoftAssertions();
        for (final Phase phase : new Phase[] {Phase.PREFACE, Phase.FIRST_FRAME}) {
            final ConnectionPhase subject = server(phase);
            softly.assertThat(subject.admit(FrameType.HELLO, false)).isEqualTo(Admission.CONNECTION_ERROR);
            softly.assertThat(subject.admit(FrameType.PING, false)).isEqualTo(Admission.CONNECTION_ERROR);
            softly.assertThat(subject.admit(APP, false)).isEqualTo(Admission.CONNECTION_ERROR);
        }
        softly.assertAll();
    }

    @Test
    void sendsAreDeferredAndIdlePingSuppressedUntilTheGateOpens() {
        final SoftAssertions softly = new SoftAssertions();
        final Map<Phase, ApplicationSend> openSend = Collections.singletonMap(Phase.OPEN, ApplicationSend.NOW);
        for (final Phase phase : establishing()) {
            final boolean open = phase == Phase.OPEN;
            for (final ConnectionPhase subject : subjectsFor(phase)) {
                softly.assertThat(subject.applicationSend())
                        .isEqualTo(openSend.getOrDefault(phase, ApplicationSend.DEFER));
            }
            softly.assertThat(server(phase).mayIdlePing()).isEqualTo(open);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("closeTransitions")
    void closeEventFromOpen(final CloseEvent event, final Phase next, final boolean due) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase subject = server(Phase.OPEN);
        event.apply(subject);
        softly.assertThat(subject.phase()).isEqualTo(next);
        softly.assertThat(subject.shouldCloseTransport()).isEqualTo(due);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closeExchangeIsPossibleInEveryEstablishingPhase(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        for (final ConnectionPhase subject : subjectsFor(established)) {
            subject.closeReceived(NO_ERROR);
            softly.assertThat(subject.phase()).isEqualTo(Phase.CLOSING);
            softly.assertThat(subject.closeExchanged()).isTrue();
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("establishingPhases")
    void closingKeepsAdmittingFramesByEstablishment(final Phase established) {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectionPhase open = server(established);
        final ConnectionPhase closing = closing(established);
        for (final int type : new int[] {FrameType.HELLO, FrameType.AUTH, FrameType.PING, FrameType.RESET, APP}) {
            for (final boolean ack : ackFlags()) {
                softly.assertThat(closing.admit(type, ack)).isEqualTo(open.admit(type, ack));
            }
        }
        softly.assertThat(closing.applicationSend()).isEqualTo(open.applicationSend());
        softly.assertThat(closing.mayIdlePing()).isEqualTo(open.mayIdlePing());
        softly.assertThat(closing.admit(FrameType.CLOSE, false)).isEqualTo(Admission.ALLOW);
        softly.assertThat(closing.admit(RESERVED, false)).isEqualTo(Admission.RESERVED);
        softly.assertAll();
    }

    @Override
    boolean isConnectionPhasePart1() {
        return true;
    }

    abstract boolean isConnectionPhasePart2();
}
