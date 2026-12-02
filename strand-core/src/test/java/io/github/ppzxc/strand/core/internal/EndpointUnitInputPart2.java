package io.github.ppzxc.strand.core.internal;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointUnitInputPart2 extends EndpointUnitInputPart1 {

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

    @Override
    boolean isEndpointUnitInputPart1() {
        return true;
    }

    abstract boolean isEndpointUnitInputPart2();
}
