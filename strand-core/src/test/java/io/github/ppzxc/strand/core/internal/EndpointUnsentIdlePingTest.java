package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointUnsentIdlePingFixture.CONFIG;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointUnsentIdlePingTest {

    static Endpoint blockedWithIdlePingQueuedAndAPeerRequestPending() {
        final Endpoint server = Drive.server(CONFIG);
        EndpointUnsentIdlePingFixture.open(server);
        Drive.receive(server, Frames.request(257, 1, new byte[0]));
        Drive.drainEvents(server);
        Drive.advance(server, 500);
        assertThat(server.nextOutput()).isNotNull();
        return server;
    }

    static List<Integer> sentFrameTypes(final Endpoint endpoint) {
        final List<Integer> types = new ArrayList<>();
        for (EndpointOutput output = endpoint.nextOutput(); output != null; output = endpoint.nextOutput()) {
            types.add(Frames.typeOf(output.bytes(), 0));
            endpoint.outputProgress(output.id(), output.bytes().length);
        }
        return types;
    }

    @Test
    void noOutputProgressClosesUnresponsiveAfterTheAckWaitSinceTheIdlePingWasQueued() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnsentIdlePingFixture.blockedWithIdlePingQueued();

        Drive.advance(server, 1000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.advance(server, 1);

        softly.assertThat(EndpointUnsentIdlePingFixture.closedReason(server).errorCode())
                .isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertThat(sentFrameTypes(server)).containsExactly(FrameType.PING, FrameType.CLOSE);
        softly.assertAll();
    }

    @Test
    void theDeadlineIsPartOfTheNextDeadlineQuery() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnsentIdlePingFixture.blockedWithIdlePingQueued();

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(1501));
        Drive.advance(server, 1001);
        softly.assertThat(Drive.drainEvents(server)).isNotEmpty();
        softly.assertAll();
    }

    @Test
    void doesNotSendAnotherCloseWhenCloseWasAlreadySent() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = blockedWithIdlePingQueuedAndAPeerRequestPending();
        server.close(ErrorCode.NO_ERROR);
        Drive.drainEvents(server);

        Drive.advance(server, 1001);

        softly.assertThat(EndpointUnsentIdlePingFixture.closedReason(server).errorCode())
                .isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertThat(sentFrameTypes(server).stream().filter(t -> t == FrameType.CLOSE))
                .hasSize(1);
        softly.assertAll();
    }

    @Test
    void doesNotSendCloseWhenCloseWasAlreadyReceived() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = blockedWithIdlePingQueuedAndAPeerRequestPending();
        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 0));
        Drive.drainEvents(server);

        Drive.advance(server, 1001);

        softly.assertThat(EndpointUnsentIdlePingFixture.closedReason(server).errorCode())
                .isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertThat(sentFrameTypes(server)).doesNotContain(FrameType.CLOSE);
        softly.assertAll();
    }

    @Test
    void anyOutputProgressCountsTheDeadlineAgain() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnsentIdlePingFixture.blockedWithIdlePingQueued();
        Drive.advance(server, 900);
        final EndpointOutput head = Drive.nextOutput(server);
        server.outputProgress(head.id(), 1);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(2401));
        Drive.advance(server, 1000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.advance(server, 1);

        softly.assertThat(EndpointUnsentIdlePingFixture.closedReason(server).errorCode())
                .isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertAll();
    }

    @Test
    void aBigFrameWrittenBitByBitIsNeverClosed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnsentIdlePingFixture.blockedWithIdlePingQueued();
        for (int i = 0; i < 20; i++) {
            Drive.advance(server, 900);
            final EndpointOutput head = Drive.nextOutput(server);
            softly.assertThat(head).isNotNull();
            server.outputProgress(head.id(), 1);
            softly.assertThat(Drive.drainEvents(server)).isEmpty();
        }
        softly.assertAll();
    }
}
