package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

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
        for (final OutboundMessage message : Drive.drainMessages(endpoint)) {
            final byte[] bytes = message.bytes();
            if (bytes.length >= Frames.HEADER_SIZE && Frames.typeOf(bytes, 0) == FrameType.CLOSE) {
                return true;
            }
        }
        return false;
    }

    private static byte[] withLength(final byte[] frame, final int extra) {
        return Arrays.copyOf(frame, frame.length + extra);
    }

    @Test
    void aWholePrefaceUnitIsAnsweredWithHello() {
        final Endpoint server = server();

        final ReceiveProgress progress = unit(server, Frames.preface());

        assertThat(progress.consumed()).isEqualTo(Frames.preface().length);
        assertThat(progress.collectionRequired()).isFalse();
        assertThat(Drive.drainMessages(server)).hasSize(1);
    }

    @Test
    void rightSizedUnitsHaveTheSameEventsAndOutputAsTheSameBytesAsAStream() {
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {1, 2, 3});
        final Endpoint byUnit = established();
        final Endpoint byStream = established();

        unit(byUnit, request);
        Drive.receive(byStream, request);

        final List<Event> unitEvents = Drive.drainEvents(byUnit);
        final List<Event> streamEvents = Drive.drainEvents(byStream);
        assertThat(unitEvents).hasSize(1);
        assertThat(unitEvents.get(0).kind()).isEqualTo(streamEvents.get(0).kind());
        assertThat(unitEvents.get(0).body()).containsExactly(1, 2, 3);
        assertThat(Drive.drainMessages(byUnit)).hasSameSizeAs(Drive.drainMessages(byStream));
    }

    @Test
    void aUnitReadsOnlyItsRangeOfTheArray() {
        final Endpoint server = established();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {7});
        final byte[] padded = new byte[request.length + 6];
        System.arraycopy(request, 0, padded, 3, request.length);

        final ReceiveProgress progress = server.receiveUnit(padded, 3, request.length, SPACE);

        assertThat(progress.consumed()).isEqualTo(request.length);
        assertThat(kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
    }

    @Test
    void aPrefaceUnitOfTheWrongSizeClosesSilently() {
        final byte[] preface = Frames.preface();
        for (final byte[] bad : new byte[][] {Arrays.copyOf(preface, 7), Arrays.copyOf(preface, 9), new byte[0]}) {
            final Endpoint server = server();

            unit(server, bad);

            assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
            assertThat(Drive.drainMessages(server)).isEmpty();
        }
    }

    @Test
    void aFirstFrameUnitTooShortToReadItsHeaderClosesSilently() {
        final byte[] hello = Frames.hello(EndpointConfig.defaults());
        final Endpoint server = server();
        unit(server, Frames.preface());
        Drive.drainMessages(server);

        unit(server, Arrays.copyOf(hello, Frames.HEADER_SIZE - 1));

        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void aHelloUnitOfTheWrongSizeIsAProtocolErrorOnceTheFirstFrameCheckPassed() {
        final byte[] hello = Frames.hello(EndpointConfig.defaults());
        for (final byte[] bad : new byte[][] {withLength(hello, 1), Arrays.copyOf(hello, hello.length - 1)}) {
            final Endpoint server = server();
            unit(server, Frames.preface());
            Drive.drainMessages(server);

            unit(server, bad);

            assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
            assertThat(sentClose(server)).isTrue();
        }
    }

    @Test
    void aFirstFrameThatIsNotHelloClosesSilently() {
        final Endpoint server = server();
        unit(server, Frames.preface());
        Drive.drainMessages(server);

        unit(server, Frames.request(REQUEST_TYPE, 1, new byte[0]));

        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        assertThat(Drive.drainMessages(server)).isEmpty();
    }

    @Test
    void aLaterUnitOfTheWrongSizeIsAProtocolErrorAndTheFrameIsNotApplied() {
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {1});
        for (final byte[] bad : new byte[][] {
            withLength(request, 1), Arrays.copyOf(request, request.length - 1), Arrays.copyOf(request, 2)
        }) {
            final Endpoint server = established();

            unit(server, bad);

            assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
            assertThat(sentClose(server)).isTrue();
        }
    }

    @Test
    void aWrongSizedCloseUnitClosesWithoutSendingClose() {
        final byte[] close = Frames.control(FrameType.CLOSE, 0, new byte[12]);
        final Endpoint server = established();

        unit(server, withLength(close, 3));

        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        assertThat(sentClose(server)).isFalse();
    }

    @Test
    void unsupportedInputInThePrefaceAndFirstFramePhasesClosesSilently() {
        final Endpoint atPreface = server();
        atPreface.receiveUnsupportedInput(SPACE);
        assertThat(kinds(atPreface)).containsExactly(Event.Kind.CLOSED);
        assertThat(Drive.drainMessages(atPreface)).isEmpty();

        final Endpoint atFirstFrame = server();
        unit(atFirstFrame, Frames.preface());
        Drive.drainMessages(atFirstFrame);
        atFirstFrame.receiveUnsupportedInput(SPACE);
        assertThat(kinds(atFirstFrame)).containsExactly(Event.Kind.CLOSED);
        assertThat(Drive.drainMessages(atFirstFrame)).isEmpty();
    }

    @Test
    void unsupportedInputAfterTheFirstFrameIsAProtocolError() {
        final Endpoint server = established();

        server.receiveUnsupportedInput(SPACE);

        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        assertThat(sentClose(server)).isTrue();
    }

    @Test
    void aUnitAboveTheMaxFrameSizeIsAProtocolError() {
        final Endpoint server = Drive.server(EndpointConfig.defaults().maxFrameSize(16384));
        unit(server, Frames.preface());
        unit(server, Frames.hello(EndpointConfig.defaults()));
        unit(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        unit(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        unit(server, Frames.request(REQUEST_TYPE, 1, new byte[16384]));

        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
        assertThat(sentClose(server)).isTrue();
    }

    @Test
    void unsupportedInputAsAnAlreadySentOrReceivedCloseSendsNoSecondClose() {
        final Endpoint closing = established();
        closing.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(closing);
        Drive.drainEvents(closing);

        closing.receiveUnsupportedInput(SPACE);

        assertThat(Drive.drainMessages(closing)).isEmpty();
    }

    @Test
    void aClientAlsoClosesSilentlyOnUnsupportedFirstInput() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);

        client.receiveUnsupportedInput(SPACE);

        assertThat(kinds(client)).containsExactly(Event.Kind.CLOSED);
        assertThat(Drive.drainMessages(client)).isEmpty();
    }

    @Test
    void stopsWithoutConsumingWhenCollectionIsNeededAndResumesWithTheSameUnit() {
        final Endpoint server = established();
        final CollectionSpace space = CollectionSpace.of(2, 8);
        final byte[] first = Frames.request(REQUEST_TYPE, 1, new byte[] {1});
        final byte[] second = Frames.request(REQUEST_TYPE, 3, new byte[] {2});
        assertThat(server.receiveUnit(first, 0, first.length, space).consumed()).isEqualTo(first.length);

        final ReceiveProgress stopped = server.receiveUnit(second, 0, second.length, space);

        assertThat(stopped.collectionRequired()).isTrue();
        assertThat(stopped.consumed()).isZero();
        assertThat(Drive.drainEvents(server)).hasSize(1);
        final ReceiveProgress resumed = server.receiveUnit(second, 0, second.length, space);
        assertThat(resumed.consumed()).isEqualTo(second.length);
        assertThat(Drive.drainEvents(server)).hasSize(1);
    }

    @Test
    void unsupportedInputAlsoStopsWhenCollectionIsNeeded() {
        final Endpoint server = established();
        final CollectionSpace space = CollectionSpace.of(2, 8);
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[0]);
        server.receiveUnit(request, 0, request.length, space);

        final ReceiveProgress stopped = server.receiveUnsupportedInput(space);

        assertThat(stopped.collectionRequired()).isTrue();
        assertThat(Drive.drainEvents(server)).hasSize(1);
        assertThat(server.receiveUnsupportedInput(space).collectionRequired()).isFalse();
        assertThat(kinds(server)).containsExactly(Event.Kind.CLOSED);
    }

    @Test
    void anEndedConnectionConsumesNothing() {
        final Endpoint server = established();
        server.disconnect();
        Drive.drainEvents(server);

        final ReceiveProgress progress = unit(server, Frames.preface());
        final ReceiveProgress unsupported = server.receiveUnsupportedInput(SPACE);

        assertThat(progress.consumed()).isZero();
        assertThat(unsupported.collectionRequired()).isFalse();
        assertThat(Drive.drainEvents(server)).isEmpty();
    }

    @Test
    void invalidRangesAreRejected() {
        final Endpoint server = established();

        assertThatIllegalArgumentException().isThrownBy(() -> server.receiveUnit(new byte[2], 1, 2, SPACE));
        assertThatIllegalArgumentException().isThrownBy(() -> server.receiveUnit(new byte[2], -1, 1, SPACE));
    }

    @Test
    void aUnitCannotFollowBytesLeftOverFromAStreamInput() {
        final Endpoint server = established();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[0]);
        Drive.receive(server, Arrays.copyOf(request, 5));

        assertThatIllegalStateException().isThrownBy(() -> unit(server, request));
    }
}
