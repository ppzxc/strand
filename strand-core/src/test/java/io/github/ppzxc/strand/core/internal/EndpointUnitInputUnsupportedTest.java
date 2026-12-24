package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointUnitInputFixture.REQUEST_TYPE;
import static io.github.ppzxc.strand.core.internal.EndpointUnitInputFixture.SPACE;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointUnitInputUnsupportedTest {

    @Test
    void unsupportedInputInThePrefaceAndFirstFramePhasesClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint atPreface = EndpointUnitInputFixture.server();
        atPreface.receiveUnsupportedInput(SPACE);
        softly.assertThat(EndpointUnitInputFixture.kinds(atPreface)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(atPreface)).isEmpty();

        final Endpoint atFirstFrame = EndpointUnitInputFixture.server();
        EndpointUnitInputFixture.unit(atFirstFrame, Frames.preface());
        Drive.drainMessages(atFirstFrame);
        atFirstFrame.receiveUnsupportedInput(SPACE);
        softly.assertThat(EndpointUnitInputFixture.kinds(atFirstFrame)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(atFirstFrame)).isEmpty();
        softly.assertAll();
    }

    @Test
    void aClientAlsoClosesSilentlyOnUnsupportedFirstInput() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        Drive.drainMessages(client);

        client.receiveUnsupportedInput(SPACE);

        softly.assertThat(EndpointUnitInputFixture.kinds(client)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(client)).isEmpty();
        softly.assertAll();
    }

    @Test
    void unsupportedInputAfterTheFirstFrameIsAProtocolError() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnitInputFixture.established();

        server.receiveUnsupportedInput(SPACE);

        softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(EndpointUnitInputFixture.sentClose(server)).isTrue();
        softly.assertAll();
    }

    @Test
    void unsupportedInputAsAnAlreadySentOrReceivedCloseSendsNoSecondClose() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint closing = EndpointUnitInputFixture.established();
        closing.close(ErrorCode.NO_ERROR);
        Drive.drainMessages(closing);
        Drive.drainEvents(closing);

        closing.receiveUnsupportedInput(SPACE);

        softly.assertThat(Drive.drainMessages(closing)).isEmpty();
        softly.assertAll();
    }

    @Test
    void unsupportedInputAlsoStopsWhenCollectionIsNeeded() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnitInputFixture.established();
        final CollectionSpace space = CollectionSpace.of(2, 8);
        final byte[] request = Frames.request(REQUEST_TYPE, 1, new byte[0]);
        server.receiveUnit(request, 0, request.length, space);

        final ReceiveProgress stopped = server.receiveUnsupportedInput(space);

        softly.assertThat(stopped.collectionRequired()).isTrue();
        softly.assertThat(Drive.drainEvents(server)).hasSize(1);
        softly.assertThat(server.receiveUnsupportedInput(space).collectionRequired())
                .isFalse();
        softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertAll();
    }
}
