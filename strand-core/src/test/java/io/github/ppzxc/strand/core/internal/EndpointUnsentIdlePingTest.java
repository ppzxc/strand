package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointUnsentIdlePingTest extends EndpointUnsentIdlePingPart0 {
    @Override
    boolean isEndpointUnsentIdlePingPart0() {
        return true;
    }

    @Test
    void doesNotSendCloseWhenCloseWasAlreadyReceived() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = blockedWithIdlePingQueuedAndAPeerRequestPending();
        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 0));
        Drive.drainEvents(server);

        Drive.advance(server, 1001);

        softly.assertThat(closedReason(server).errorCode()).isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertThat(sentFrameTypes(server)).doesNotContain(FrameType.CLOSE);
        softly.assertAll();
    }

    @Test
    void anyOutputProgressCountsTheDeadlineAgain() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = blockedWithIdlePingQueued();
        Drive.advance(server, 900);
        final EndpointOutput head = Drive.nextOutput(server);
        server.outputProgress(head.id(), 1);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(2401));
        Drive.advance(server, 1000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.advance(server, 1);

        softly.assertThat(closedReason(server).errorCode()).isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertAll();
    }

    @Test
    void aBigFrameWrittenBitByBitIsNeverClosed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = blockedWithIdlePingQueued();
        for (int i = 0; i < 20; i++) {
            Drive.advance(server, 900);
            final EndpointOutput head = Drive.nextOutput(server);
            softly.assertThat(head).isNotNull();
            server.outputProgress(head.id(), 1);
            softly.assertThat(Drive.drainEvents(server)).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void theAckWaitOfAHandedOffIdlePingStartsAtHandOff() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = blockedWithIdlePingQueued();
        Drive.advance(server, 900);
        final EndpointOutput ping = Drive.nextOutput(server);
        server.outputProgress(ping.id(), ping.bytes().length);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(2401));
        Drive.advance(server, 1000);
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        Drive.advance(server, 1);

        softly.assertThat(closedReason(server).errorCode()).isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertAll();
    }

    @Test
    void aDrainedIdlePingKeepsTheAckWaitFromTheHandOff() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(CONFIG);
        Drive.receive(server, EndpointTest.bytes(PREFACE));
        Drive.receive(server, EndpointTest.bytes(HELLO));
        Drive.receive(server, EndpointTest.bytes(HELLO_ACK));
        Drive.receive(server, EndpointTest.bytes(AUTH_ANONYMOUS));
        Drive.drainEvents(server);
        Drive.drainMessages(server);
        Drive.advance(server, 500);
        Drive.drainMessages(server);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.of(1501));
        Drive.advance(server, 1001);
        softly.assertThat(closedReason(server).errorCode()).isEqualTo(ErrorCode.UNRESPONSIVE);
        softly.assertAll();
    }

    @Test
    void anAckBeforeTheHandOffEndsTheRule() {
        final Endpoint server = blockedWithIdlePingQueued();
        Drive.receive(server, Frames.control(FrameType.PING, 1, new byte[8]));
        Drive.drainEvents(server);

        Drive.advance(server, 5000);

        assertThat(Drive.drainEvents(server)).extracting(Event::kind).doesNotContain(Event.Kind.CLOSED);
    }

    @Test
    void anApplicationPingBlockedInTheQueueIsNotSubjectToTheRule() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server =
                Drive.server(EndpointConfig.defaults().idleIntervalMs(0).ackTimeoutMs(1000));
        open(server);
        server.ping(new byte[8]);

        softly.assertThat(server.nextDeadline()).isEqualTo(OptionalLong.empty());
        Drive.advance(server, 100_000);

        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void theBlockedHelloIsNotSubjectToTheRule() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client =
                Endpoint.client(EndpointConfig.defaults().idleIntervalMs(500).ackTimeoutMs(1000));

        softly.assertThat(client.nextDeadline()).isEqualTo(OptionalLong.empty());
        Drive.advance(client, 100_000);

        softly.assertThat(Drive.drainEvents(client)).isEmpty();
        softly.assertAll();
    }
}
