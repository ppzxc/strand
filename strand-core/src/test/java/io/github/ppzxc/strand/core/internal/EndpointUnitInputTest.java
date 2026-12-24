package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointUnitInputFixture.REQUEST_TYPE;
import static io.github.ppzxc.strand.core.internal.EndpointUnitInputFixture.SPACE;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointUnitInputTest {

    @Test
    void rightSizedUnitsHaveTheSameEventsAndOutputAsTheSameBytesAsAStream() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {1, 2, 3});
        final Endpoint byUnit = EndpointUnitInputFixture.established();
        final Endpoint byStream = EndpointUnitInputFixture.established();

        EndpointUnitInputFixture.unit(byUnit, request);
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
        final Endpoint server = EndpointUnitInputFixture.established();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {7});
        final byte[] padded = new byte[request.length + 6];
        System.arraycopy(request, 0, padded, 3, request.length);

        final ReceiveProgress progress = server.receiveUnit(padded, 3, request.length, SPACE);

        softly.assertThat(progress.consumed()).isEqualTo(request.length);
        softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.REQUEST_RECEIVED);
        softly.assertAll();
    }

    @Test
    void aLaterUnitOfTheWrongSizeIsAProtocolErrorAndTheFrameIsNotApplied() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[] {1});
        for (final byte[] bad : new byte[][] {
            EndpointUnitInputFixture.withLength(request, 1),
            Arrays.copyOf(request, request.length - 1),
            Arrays.copyOf(request, 2)
        }) {
            final Endpoint server = EndpointUnitInputFixture.established();

            EndpointUnitInputFixture.unit(server, bad);

            softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
            softly.assertThat(EndpointUnitInputFixture.sentClose(server)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void aWrongSizedCloseUnitClosesWithoutSendingClose() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] close = Frames.control(FrameType.CLOSE, 0, new byte[12]);
        final Endpoint server = EndpointUnitInputFixture.established();

        EndpointUnitInputFixture.unit(server, EndpointUnitInputFixture.withLength(close, 3));

        softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(EndpointUnitInputFixture.sentClose(server)).isFalse();
        softly.assertAll();
    }

    @Test
    void aUnitAboveTheMaxFrameSizeIsAProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(EndpointConfig.defaults().maxFrameSize(16_384));
        EndpointUnitInputFixture.unit(server, Frames.preface());
        EndpointUnitInputFixture.unit(server, Frames.hello(EndpointConfig.defaults()));
        EndpointUnitInputFixture.unit(server, Frames.control(FrameType.HELLO, Flags.ACK, new byte[0]));
        EndpointUnitInputFixture.unit(server, Frames.auth("ANONYMOUS", new byte[0]));
        Drive.drainMessages(server);
        Drive.drainEvents(server);

        EndpointUnitInputFixture.unit(server, Frames.request(REQUEST_TYPE, 1, new byte[16_384]));

        softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(EndpointUnitInputFixture.sentClose(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void invalidRangesAreRejected() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnitInputFixture.established();

        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.receiveUnit(new byte[2], 1, 2, SPACE));
        softly.assertThatIllegalArgumentException().isThrownBy(() -> server.receiveUnit(new byte[2], -1, 1, SPACE));
        softly.assertAll();
    }

    @Test
    void stopsWithoutConsumingWhenCollectionIsNeededAndResumesWithTheSameUnit() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnitInputFixture.established();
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
    void anEndedConnectionConsumesNothing() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnitInputFixture.established();
        server.disconnect();
        Drive.drainEvents(server);

        final ReceiveProgress progress = EndpointUnitInputFixture.unit(server, Frames.preface());
        final ReceiveProgress unsupported = server.receiveUnsupportedInput(SPACE);

        softly.assertThat(progress.consumed()).isZero();
        softly.assertThat(unsupported.collectionRequired()).isFalse();
        softly.assertThat(Drive.drainEvents(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void aUnitCannotFollowBytesLeftOverFromAStreamInput() {
        final Endpoint server = EndpointUnitInputFixture.established();
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[0]);
        Drive.receive(server, Arrays.copyOf(request, 5));

        assertThatIllegalStateException().isThrownBy(() -> EndpointUnitInputFixture.unit(server, request));
    }
}
