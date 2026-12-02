package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointUnitInputTest {

    private static final int REQUEST_TYPE = 257;
    private static final CollectionSpace SPACE = EndpointDriver.ROOMY;

    private static Endpoint server() {
        return Drive.server(EndpointConfig.defaults());
    }

    private static ReceiveProgress unit(final Endpoint endpoint, final byte[] bytes) {
        final ReceiveProgress progress = endpoint.receiveUnit(bytes, 0, bytes.length, SPACE);
        Drive.settle(endpoint);
        return progress;
    }

    private static Endpoint established() {
        final Endpoint server = server();
        unit(server, Frames.preface());
        unit(server, Frames.hello(EndpointConfig.defaults()));
        unit(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        unit(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    private static List<Event.Kind> kinds(final Endpoint endpoint) {
        final List<Event.Kind> kinds = new ArrayList<>();
        for (final Event event : Drive.drainEvents(endpoint)) {
            kinds.add(event.kind());
        }
        return kinds;
    }

    private static boolean sentClose(final Endpoint endpoint) {
        boolean found = false;
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            final byte[] bytes = message.bytes();
            if (bytes.length >= Frames.HEADER_SIZE && Frames.typeOf(bytes, 0) == FrameType.CLOSE) {
                found = true;
            }
        }
        return found;
    }

    private static byte[] withLength(final byte[] frame, final int extra) {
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

    @Test
    void aUnitReadsOnlyItsRangeOfTheArray() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {7});
        final byte[] padded = new byte[request.length + 6];
        System.arraycopy(request, 0, padded, 3, request.length);

        final ReceiveProgress progress = server.receiveUnit(padded, 3, request.length, SPACE);

        softly.assertThat(progress.consumed()).isEqualTo(request.length);
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void aPrefaceUnitOfTheWrongSizeClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] preface = Frames.preface();
        for (final byte[] bad : new byte[][] {Arrays.copyOf(preface, 7), Arrays.copyOf(preface, 9), new byte[0]}) {
            final Endpoint server = server();

            unit(server, bad);

            softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
            softly.assertThat(Drive.drainMessages(server)).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void aFirstFrameUnitTooShortToReadItsHeaderClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] hello = Frames.hello(EndpointConfig.defaults());
        final Endpoint server = server();
        unit(server, Frames.preface());
        Drive.drainMessages(server);

        unit(server, Arrays.copyOf(hello, Frames.HEADER_SIZE - 1));

        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void aHelloUnitOfTheWrongSizeIsAProtocolErrorOnceTheFirstFrameCheckPassed() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] hello = Frames.hello(EndpointConfig.defaults());
        for (final byte[] bad : new byte[][] {withLength(hello, 1), Arrays.copyOf(hello, hello.length - 1)}) {
            final Endpoint server = server();
            unit(server, Frames.preface());
            Drive.drainMessages(server);

            unit(server, bad);

            softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
            softly.assertThat(sentClose(server)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void aFirstFrameThatIsNotHelloClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = server();
        unit(server, Frames.preface());
        Drive.drainMessages(server);

        unit(server, Frames.request(REQUEST_TYPE, 1, new byte[0]));

        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void aLaterUnitOfTheWrongSizeIsAProtocolErrorAndTheFrameIsNotApplied() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {1});
        for (final byte[] bad : new byte[][] {
            withLength(request, 1), Arrays.copyOf(request, request.length - 1), Arrays.copyOf(request, 2)
        }) {
            final Endpoint server = established();

            unit(server, bad);

            softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
            softly.assertThat(sentClose(server)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void aWrongSizedCloseUnitClosesWithoutSendingClose() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] close = Frames.control(FrameType.CLOSE, 0, new byte[12]);
        final Endpoint server = established();

        unit(server, withLength(close, 3));

        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(sentClose(server)).isFalse();
        softly.assertAll();
    }

    @Test
    void unsupportedInputInThePrefaceAndFirstFramePhasesClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint atPreface = server();
        atPreface.receiveUnsupportedInput(SPACE);
        softly.assertThat(kinds(atPreface)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(atPreface)).isEmpty();

        final Endpoint atFirstFrame = server();
        unit(atFirstFrame, Frames.preface());
        Drive.drainMessages(atFirstFrame);
        atFirstFrame.receiveUnsupportedInput(SPACE);
        softly.assertThat(kinds(atFirstFrame)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(atFirstFrame)).isEmpty();
        softly.assertAll();
    }

    @Test
    void unsupportedInputAfterTheFirstFrameIsAProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        server.receiveUnsupportedInput(SPACE);

        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(sentClose(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void aUnitAboveTheMaxFrameSizeIsAProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(EndpointConfig.defaults().maxFrameSize(16_384));
        unit(server, Frames.preface());
        unit(server, Frames.hello(EndpointConfig.defaults()));
        unit(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        unit(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        unit(server, Frames.request(REQUEST_TYPE, 1, new byte[16_384]));

        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(sentClose(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void unsupportedInputAsAnAlreadySentOrReceivedCloseSendsNoSecondClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint closing = established();
        closing.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(closing);
        Drive.drainEvents(closing);

        closing.receiveUnsupportedInput(SPACE);

        softly.assertThat(Drive.drainMessages(closing)).isEmpty();
        softly.assertAll();
    }

    @Test
    void aClientAlsoClosesSilentlyOnUnsupportedFirstInput() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);

        client.receiveUnsupportedInput(SPACE);

        softly.assertThat(kinds(client)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void stopsWithoutConsumingWhenCollectionIsNeededAndResumesWithTheSameUnit() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        final CollectionSpace space = CollectionSpace.of(2, 8);
        final byte[] first = Frames.request(REQUEST_TYPE, 1, new byte[] {1});
        final byte[] second = Frames.request(REQUEST_TYPE, 3, new byte[] {2});
        softly.assertThat(server.receiveUnit(first, 0, first.length, space).consumed())
                .isEqualTo(first.length);

        final ReceiveProgress stopped = server.receiveUnit(second, 0, second.length, space);

        softly.assertThat(stopped.collectionRequired()).isTrue();
        softly.assertThat(stopped.consumed()).isZero();
        softly.assertThat(Drive.drainEvents(server)).hasSize(1);
        final ReceiveProgress resumed = server.receiveUnit(second, 0, second.length, space);
        softly.assertThat(resumed.consumed()).isEqualTo(second.length);
        softly.assertThat(Drive.drainEvents(server)).hasSize(1);
        softly.assertAll();
    }

    @Test
    void unsupportedInputAlsoStopsWhenCollectionIsNeeded() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        final CollectionSpace space = CollectionSpace.of(2, 8);
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[0]);
        server.receiveUnit(request, 0, request.length, space);

        final ReceiveProgress stopped = server.receiveUnsupportedInput(space);

        softly.assertThat(stopped.collectionRequired()).isTrue();
        softly.assertThat(Drive.drainEvents(server)).hasSize(1);
        softly.assertThat(server.receiveUnsupportedInput(space).collectionRequired())
                .isFalse();
        softly.assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void anEndedConnectionConsumesNothing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();
        server.disconnect();
        Drive.drainEvents(server);

        final ReceiveProgress progress = unit(server, Frames.preface());
        final ReceiveProgress unsupported = server.receiveUnsupportedInput(SPACE);

        softly.assertThat(progress.consumed()).isZero();
        softly.assertThat(unsupported.collectionRequired()).isFalse();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void invalidRangesAreRejected() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = established();

        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.receiveUnit(new byte[2], 1, 2, SPACE));
        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.receiveUnit(new byte[2], -1, 1, SPACE));
        softly.assertAll();
    }

    @Test
    void aUnitCannotFollowBytesLeftOverFromAStreamInput() {
        final Endpoint server = established();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[0]);
        Drive.receive(server, Arrays.copyOf(request, 5));

        assertThatIllegalStateException().isThrownBy(() -> unit(server, request));
    }
}
