package io.github.ppzxc.strand.core.internal;

import static io.github.ppzxc.strand.core.internal.EndpointUnitInputFixture.REQUEST_TYPE;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointUnitInputHandshakeTest {

    @Test
    void aWholePrefaceUnitIsAnsweredWithHello() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnitInputFixture.server();

        final ReceiveProgress progress = EndpointUnitInputFixture.unit(server, Frames.preface());

        softly.assertThat(progress.consumed()).isEqualTo(Frames.preface().length);
        softly.assertThat(progress.collectionRequired()).isFalse();
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        softly.assertAll();
    }

    @Test
    void aPrefaceUnitOfTheWrongSizeClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] preface = Frames.preface();
        for (final byte[] bad : new byte[][] {Arrays.copyOf(preface, 7), Arrays.copyOf(preface, 9), new byte[0]}) {
            final Endpoint server = EndpointUnitInputFixture.server();

            EndpointUnitInputFixture.unit(server, bad);

            softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
            softly.assertThat(Drive.drainMessages(server)).isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void aFirstFrameUnitTooShortToReadItsHeaderClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] hello = Frames.hello(EndpointConfig.defaults());
        final Endpoint server = EndpointUnitInputFixture.server();
        EndpointUnitInputFixture.unit(server, Frames.preface());
        Drive.drainMessages(server);

        EndpointUnitInputFixture.unit(server, Arrays.copyOf(hello, Frames.HEADER_SIZE - 1));

        softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }

    @Test
    void aHelloUnitOfTheWrongSizeIsAProtocolErrorOnceTheFirstFrameCheckPassed() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] hello = Frames.hello(EndpointConfig.defaults());
        for (final byte[] bad :
                new byte[][] {EndpointUnitInputFixture.withLength(hello, 1), Arrays.copyOf(hello, hello.length - 1)}) {
            final Endpoint server = EndpointUnitInputFixture.server();
            EndpointUnitInputFixture.unit(server, Frames.preface());
            Drive.drainMessages(server);

            EndpointUnitInputFixture.unit(server, bad);

            softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
            softly.assertThat(EndpointUnitInputFixture.sentClose(server)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void aFirstFrameThatIsNotHelloClosesSilently() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = EndpointUnitInputFixture.server();
        EndpointUnitInputFixture.unit(server, Frames.preface());
        Drive.drainMessages(server);

        EndpointUnitInputFixture.unit(server, Frames.request(REQUEST_TYPE, 1, new byte[0]));

        softly.assertThat(EndpointUnitInputFixture.kinds(server)).containsExactly(Event.Kind.CLOSED);
        softly.assertThat(Drive.drainMessages(server)).isEmpty();
        softly.assertAll();
    }
}
