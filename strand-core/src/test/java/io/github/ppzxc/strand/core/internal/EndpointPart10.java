package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
abstract class EndpointPart10 extends EndpointPart9 {

    @Test
    void firstFrameHelloAboveTheOwnLimitClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, bytes("00003ffd 0001 00 00 0000000000000000 0000 0000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void firstFrameOfTheWrongTypeAboveTheOwnLimitClosesSilently() {
        final Endpoint server = serverAfterPreface(EndpointConfig.defaults().maxFrameSize(16_384));

        Drive.receive(server, bytes("00003ffd 0002 00 00 0000000000000000 0000 0000"));

        assertClosedSilently(server);
    }

    @Test
    void firstFrameHelloWithExtensionsClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes("000000140001000000000000000000000004000000090000"));

        assertClosedWithProtocolError(server);
    }

    @Test
    void maxFrameSizeAtTheRangeBoundsIsAccepted() {
        for (final String size : new String[] {"00004000", "00100000"}) {
            final Endpoint server = serverAfterPreface();

            Drive.receive(server, bytes(helloWith("0001" + size)));

            assertThat(sent(server)).isEqualTo(HELLO_ACK);
        }
    }

    @Test
    void maxFrameSizeOutsideTheRangeClosesWithProtocolError() {
        for (final String size : new String[] {"00003fff", "00100001"}) {
            final Endpoint server = serverAfterPreface();

            Drive.receive(server, bytes(helloWith("0001" + size)));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void helloPayloadThatIsNotAMultipleOfSixClosesWithProtocolError() {
        final Endpoint server = serverAfterPreface();

        Drive.receive(server, bytes(helloWith("0000000000")));

        assertClosedWithProtocolError(server);
    }

    @Test
    void duplicateKnownOrUnknownIdentifiersCloseWithProtocolError() {
        for (final String payload : new String[] {"000200000064" + "000200000032", "00ff00000001" + "00ff00000002"}) {
            final Endpoint server = serverAfterPreface();

            Drive.receive(server, bytes(helloWith(payload)));

            assertClosedWithProtocolError(server);
        }
    }

    @Test
    void unknownIdentifiersAreIgnored() {
        final Endpoint server = serverAfterPreface();
        final StringBuilder payload = new StringBuilder();
        for (int id = 0x1000; id < 0x1000 + 63; id++) {
            payload.append(String.format(Locale.ROOT, "%04x00000000", id));
        }

        Drive.receive(server, bytes(helloWith(payload + "000200000002")));

        assertThat(sent(server)).isEqualTo(HELLO_ACK);
    }

    @Override
    boolean isEndpointPart9() {
        return true;
    }

    abstract boolean isEndpointPart10();
}
