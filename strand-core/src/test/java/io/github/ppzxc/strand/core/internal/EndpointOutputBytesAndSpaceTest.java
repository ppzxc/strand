package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointOutputBytesAndSpaceTest {

    @Test
    void neededSpaceMatchesTheConservativeBoundOfBoundedReceive() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(Endpoint.eventsNeeded(0)).isEqualTo(2);
        softly.assertThat(Endpoint.eventsNeeded(7)).isEqualTo(9);
        softly.assertThat(Endpoint.outputsNeeded(0, 0, 0)).isEqualTo(4);
        softly.assertThat(Endpoint.outputsNeeded(7, 2, 3)).isEqualTo(16);
        softly.assertAll();
    }

    @Test
    void exactlyTheNeededSpaceSuffices() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        final byte[] hello = Frames.hello(EndpointConfig.defaults());
        final CollectionSpace space =
                CollectionSpace.of((int) Endpoint.eventsNeeded(0), (int) Endpoint.outputsNeeded(0, 0, 0) + 2);

        final ReceiveProgress progress = client.receiveBounded(hello, 0, hello.length, 8, space);

        softly.assertThat(progress.consumed()).isEqualTo(hello.length);
        softly.assertThat(progress.collectionRequired()).isFalse();
        softly.assertAll();
    }

    @Test
    void pendingOutputBytesCountsQueuedAndTheUnwrittenRemainder() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());

        final long total = (long) Frames.preface().length + Frames.hello(EndpointConfig.defaults()).length;
        softly.assertThat(client.pendingOutputBytes()).isEqualTo(total);

        final EndpointOutput first = Drive.nextOutput(client);
        client.outputProgress(first.id(), 3);
        softly.assertThat(client.pendingOutputBytes()).isEqualTo(total - 3);

        client.outputProgress(first.id(), first.length() - 3);
        softly.assertThat(client.pendingOutputBytes()).isEqualTo(total - first.length());
        softly.assertAll();
    }

    @Test
    void pendingOutputBytesIsZeroAfterDisconnectInProgressReportingMode() {
        final Endpoint client = Endpoint.client(EndpointConfig.defaults());
        client.nextOutput();

        client.disconnect();

        assertThat(client.pendingOutputBytes()).isZero();
    }
}
