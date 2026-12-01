package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class EndpointBoundedReceiveTest {
    @Test
    void borrowedPartialInputIsCopiedAndResumed() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        final byte[] first = EndpointTest.bytes("c0de5354");
        softly.assertThat(server.receiveBounded(first, 0, first.length, 1, EndpointDriver.ROOMY)
                        .consumed())
                .isEqualTo(4);
        Arrays.fill(first, (byte) 0);
        final byte[] rest = EndpointTest.bytes("52300000" + "0000001000010000000000000000000000000000");
        softly.assertThat(server.receiveBounded(rest, 0, rest.length, 1, EndpointDriver.ROOMY)
                        .consumed())
                .isEqualTo(4);
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        softly.assertThat(server.receiveBounded(rest, 4, rest.length - 4, 1, EndpointDriver.ROOMY)
                        .consumed())
                .isEqualTo(20);
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        softly.assertAll();
    }

    @Test
    void resumesAtTheUnconsumedUnit() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        final byte[] input = EndpointTest.bytes("c0de535452300000" + "0000001000010000000000000000000000000000");

        final int first = server.receiveBounded(input, 0, input.length, 1, EndpointDriver.ROOMY)
                .consumed();
        softly.assertThat(first).isEqualTo(8);
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        final int second = server.receiveBounded(input, first, input.length - first, 1, EndpointDriver.ROOMY)
                .consumed();
        softly.assertThat(second).isEqualTo(20);
        softly.assertThat(Drive.drainMessages(server)).hasSize(1);
        softly.assertAll();
    }

    private static Endpoint openServer() {
        final Endpoint server = Drive.server(EndpointConfig.defaults());
        Drive.receive(server, EndpointTest.bytes("c0de535452300000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010000000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001000010100000000000000000000000000"));
        Drive.receive(server, EndpointTest.bytes("0000001a0005000000000000000000000000000009414e4f4e594d4f5553"));
        Drive.drainMessages(server);
        Drive.drainEvents(server);
        return server;
    }

    private static byte[] concat(final byte[]... parts) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts) {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    @Test
    void stopsBeforeAUnitWhoseEventSpaceIsNotReservedAndResumesAfterCollection() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        server.request(257, new byte[0]);
        server.request(257, new byte[0]);
        server.request(257, new byte[0]);
        Drive.drainMessages(server);
        final byte[] request = Frames.request(257, 1, new byte[0]);
        final byte[] input = concat(request, Frames.close(ErrorCode.NO_ERROR, 0));

        final ReceiveProgress first = server.receiveBounded(input, 0, input.length, 10, CollectionSpace.of(5, 1000));

        softly.assertThat(first.consumed()).isEqualTo(request.length);
        softly.assertThat(first.collectionRequired()).isTrue();
        softly.assertThat(server.drainEvents(1)).extracting(Event::kind).containsExactly(Event.Kind.REQUEST_RECEIVED);

        server.respond(1, 0, new byte[0]);
        final ReceiveProgress second = server.receiveBounded(
                input, first.consumed(), input.length - first.consumed(), 10, CollectionSpace.of(5, 1000));

        softly.assertThat(second.consumed()).isEqualTo(input.length - request.length);
        softly.assertThat(second.collectionRequired()).isFalse();
        softly.assertThat(Drive.drainEvents(server))
                .extracting(Event::kind)
                .containsExactly(Event.Kind.RESULT, Event.Kind.RESULT, Event.Kind.RESULT, Event.Kind.CLOSED);
        softly.assertAll();
    }

    @Test
    void stopsBeforeAUnitWhoseOutputSpaceIsNotReserved() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint server = openServer();
        final byte[] ping = EndpointTest.bytes("00000018 0002 00 00 0000000000000000 0000 0000 0102030405060708");
        final byte[] input = concat(ping, ping, ping);

        final ReceiveProgress first = server.receiveBounded(input, 0, input.length, 10, CollectionSpace.of(100, 5));

        softly.assertThat(first.consumed()).isEqualTo(2 * ping.length);
        softly.assertThat(first.collectionRequired()).isTrue();
        softly.assertThat(Drive.drainMessages(server)).hasSize(2);
        final ReceiveProgress second = server.receiveBounded(
                input, first.consumed(), input.length - first.consumed(), 10, CollectionSpace.of(100, 5));
        softly.assertThat(second.consumed()).isEqualTo(ping.length);
        softly.assertThat(second.collectionRequired()).isFalse();
        softly.assertAll();
    }

    @Test
    void rejectsSpaceThatCannotHoldEvenOneUnitWhenNothingIsWaitingForCollection() {
        final Endpoint server = openServer();
        final byte[] input = Frames.request(257, 1, new byte[0]);

        assertThatIllegalStateException()
                .isThrownBy(() -> server.receiveBounded(input, 0, input.length, 1, CollectionSpace.of(1, 1)));
    }
}
