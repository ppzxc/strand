package io.github.ppzxc.strand.core.internal;

import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointUnitInputPart1 extends EndpointUnitInputPart0 {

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

    @Override
    boolean isEndpointUnitInputPart0() {
        return true;
    }

    abstract boolean isEndpointUnitInputPart1();
}
