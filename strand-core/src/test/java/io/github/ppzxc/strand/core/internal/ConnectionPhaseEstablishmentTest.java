package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.apply;
import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.establishing;
import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.server;
import static io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.subjectsFor;

import io.github.ppzxc.strand.core.internal.ConnectionPhase.ApplicationSend;
import io.github.ppzxc.strand.core.internal.ConnectionPhase.Phase;
import io.github.ppzxc.strand.core.internal.ConnectionPhaseFixture.Event;
import java.util.Collections;
import java.util.Map;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ConnectionPhaseEstablishmentTest {

    static Stream<Arguments> transitions() {
        return Stream.of(
                Arguments.of(Phase.PREFACE, Event.PREFACE, Phase.FIRST_FRAME),
                Arguments.of(Phase.FIRST_FRAME, Event.FIRST_FRAME, Phase.PEER_HELLO),
                Arguments.of(Phase.PEER_HELLO, Event.PEER_HELLO, Phase.OWN_HELLO_ACK),
                Arguments.of(Phase.OWN_HELLO_ACK, Event.OWN_HELLO_ACK, Phase.AUTH),
                Arguments.of(Phase.AUTH, Event.AUTH_GATE, Phase.OPEN));
    }

    static Stream<Phase> establishingPhases() {
        return Stream.of(establishing());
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
        final ConnectionPhase advancing = server(from);
        apply(event, advancing);
        softly.assertThat(advancing.phase()).isEqualTo(destination);
        establishingPhases().filter(phase -> phase != from).forEach(phase -> {
            final ConnectionPhase subject = server(phase);
            softly.assertThatThrownBy(() -> apply(event, subject)).isInstanceOf(IllegalStateException.class);
            softly.assertThat(subject.phase()).isEqualTo(phase);
        });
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
}
