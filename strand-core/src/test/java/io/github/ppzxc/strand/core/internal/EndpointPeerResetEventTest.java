package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalLong;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointPeerResetEventTest {

    private static final int REQUEST_TYPE = 0x0100;
    private static final byte[] NO_BYTES = new byte[0];

    private static Endpoint establishedServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().knownTypes(Collections.singleton(REQUEST_TYPE)));
        Drive.receive(server, Frames.preface());
        Drive.receive(server, Frames.hello(EndpointConfig.defaults()));
        Drive.receive(server, Frames.control(FrameType.HELLO, Flags.ACK, NO_BYTES));
        Drive.receive(server, Frames.auth("ANONYMOUS", NO_BYTES));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    private static void receiveRequest(final Endpoint server, final long streamId) {
        Drive.receive(server, Frames.request(REQUEST_TYPE, streamId, NO_BYTES));
    }

    private static List<Event.Kind> kinds(final List<Event> events) {
        final ArrayList<Event.Kind> kinds = new ArrayList<>();
        events.forEach(event -> kinds.add(event.kind()));
        return kinds;
    }

    @Test
    void resetOfADeliveredRequestIsReportedWithItsStreamAndErrorCode() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();
        receiveRequest(server, 1);
        Drive.drainEvents(server);

        Drive.receive(server, Frames.reset(1, 4));

        final List<Event> events = Drive.drainEvents(server);
        softly.assertThat(events).singleElement().satisfies(event -> {
            softly.assertThat(event.kind()).isEqualTo(Event.Kind.REQUEST_RESET);
            softly.assertThat(event.streamId()).isEqualTo(1);
            softly.assertThat(event.resetErrorCode()).isEqualTo(OptionalLong.of(4));
        });
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void theErrorCodeIsKeptAsReceivedEvenWhenItIsReservedOrCloseOnly() {
        for (final long code : new long[] {0, 1, 5, 7, 8, 0xffffffffL}) {
            final Endpoint server = establishedServer();
            receiveRequest(server, 1);
            Drive.drainEvents(server);

            Drive.receive(server, Frames.reset(1, (int) code));

            assertThat(Drive.drainEvents(server))
                    .singleElement()
                    .satisfies(event -> assertThat(event.resetErrorCode()).isEqualTo(OptionalLong.of(code)));
        }
    }

    @Test
    void aResetThatArrivesBeforeTheRequestWasDrainedFollowsItsRequestInOrder() {
        final Endpoint server = establishedServer();
        receiveRequest(server, 1);

        Drive.receive(server, Frames.reset(1, 4));

        assertThat(kinds(Drive.drainEvents(server)))
                .containsExactly(Event.Kind.REQUEST_RECEIVED, Event.Kind.REQUEST_RESET);
    }

    @Test
    void anAnsweredStreamAndAnUnknownStreamAreNotReported() {
        final Endpoint server = establishedServer();
        receiveRequest(server, 1);
        Drive.drainEvents(server);
        server.respond(1, 0, NO_BYTES);

        Drive.receive(server, Frames.reset(1, 4));
        Drive.receive(server, Frames.reset(3, 4));

        assertThat(Drive.drainEvents(server)).isEmpty();
    }

    @Test
    void aRefusedRequestIsNotReportedWhenThePeerResetsItToo() {
        final Endpoint server = establishedServer();
        receiveRequest(server, 1);
        Drive.drainEvents(server);
        server.refuseRequest(1);

        Drive.receive(server, Frames.reset(1, 4));

        assertThat(Drive.drainEvents(server)).isEmpty();
    }

    @Test
    void theBoundedDrainKeepsTheOrderOfARequestAndItsReset() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = establishedServer();
        receiveRequest(server, 1);
        Drive.receive(server, Frames.reset(1, 4));

        final List<Event> first = server.drainEvents(1);
        final List<Event> second = server.drainEvents(1);

        softly.assertThat(kinds(first)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertThat(kinds(second)).containsExactly(Event.Kind.REQUEST_RESET);
        softly.assertAll();
    }
}
