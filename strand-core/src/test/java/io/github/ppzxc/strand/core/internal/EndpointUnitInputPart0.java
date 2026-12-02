package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointUnitInputPart0 {

    static final int REQUEST_TYPE = 257;
    static final CollectionSpace SPACE = EndpointDriver.ROOMY;

    static Endpoint server() {
        return Drive.server(EndpointConfig.defaults());
    }

    static ReceiveProgress unit(final Endpoint endpoint, final byte[] bytes) {
        final ReceiveProgress progress = endpoint.receiveUnit(bytes, 0, bytes.length, SPACE);
        Drive.settle(endpoint);
        return progress;
    }

    static Endpoint established() {
        final Endpoint server = server();
        unit(server, Frames.preface());
        unit(server, Frames.hello(EndpointConfig.defaults()));
        unit(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        unit(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    static List<Event.Kind> kinds(final Endpoint endpoint) {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : Drive.drainEvents(endpoint)) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    static boolean sentClose(final Endpoint endpoint) {
        boolean found = false;
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            final byte[] bytes = message.bytes();
            if (bytes.length >= Frames.HEADER_SIZE && Frames.typeOf(bytes, 0) == FrameType.CLOSE) {
                found = true;
            }
        }
        return found;
    }

    static byte[] withLength(final byte[] frame, final int extra) {
        return Arrays.copyOf(frame, frame.length + extra);
    }

    @Test
    void aWholePrefaceUnitIsAnsweredWithHello() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = server();

        final ReceiveProgress progress = unit(server, Frames.preface());

        softly.assertThat(progress.consumed()).isEqualTo(Frames.preface().length);
        softly.assertThat(progress.collectionRequired()).isFalse();
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        softly.assertAll();
    }

    @Test
    void rightSizedUnitsHaveTheSameEventsAndOutputAsTheSameBytesAsAStream() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {1, 2, 3});
        final Endpoint byUnit = established();
        final Endpoint byStream = established();

        unit(byUnit, request);
        Drive.receive(byStream, request);

        final List<Event> unitEvents = Drive.drainEvents(byUnit);
        final List<Event> streamEvents = Drive.drainEvents(byStream);
        softly.assertThat(unitEvents).hasSize(1);
        softly.assertThat(unitEvents.get(0).kind())
                .isEqualTo(streamEvents.get(0).kind());
        softly.assertThat(unitEvents.get(0).body()).containsExactly(1, 2, 3);
        softly.assertThat(Drive.drainMessages(byUnit)).hasSameSizeAs(Drive.drainMessages(byStream));
        softly.assertAll();
    }

    abstract boolean isEndpointUnitInputPart0();
}
