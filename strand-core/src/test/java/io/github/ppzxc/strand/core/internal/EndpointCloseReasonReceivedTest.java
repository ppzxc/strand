package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class EndpointCloseReasonReceivedTest {

    private static byte[] utf8(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String repeated(final char value, final int count) {
        final char[] chars = new char[count];
        Arrays.fill(chars, value);
        return new String(chars);
    }

    private static Optional<String> reasonAfter(final int errorCode, final byte[] reason) {
        final Endpoint server = EndpointCloseReasonFixture.openServer();
        Drive.receive(server, Frames.close(errorCode, 0, reason));
        return EndpointCloseReasonFixture.closedReason(server).reason();
    }

    private static Endpoint clientWithPendingRequest() {
        final Endpoint client = EndpointCloseReasonFixture.openClient();
        client.request(257, new byte[0]);
        Drive.drainMessages(client);
        return client;
    }

    @Test
    void theReasonOfThePeerCloseThatEndedTheConnectionIsReported() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(reasonAfter(ErrorCode.NO_ERROR, utf8("점검"))).contains("점검");
        softly.assertThat(reasonAfter(ErrorCode.EXCESSIVE_USE, utf8("quota"))).contains("quota");
        softly.assertThat(reasonAfter(ErrorCode.EXCESSIVE_USE, new byte[0])).isEmpty();
        softly.assertAll();
    }

    @Test
    void theReasonIsCutAtTheLimitOnAUtf8Boundary() {
        final SoftAssertions softly = new SoftAssertions();
        final int limit = Endpoint.MAX_REASON_BYTES;

        softly.assertThat(reasonAfter(ErrorCode.NO_ERROR, utf8(repeated('a', limit))))
                .contains(repeated('a', limit));
        softly.assertThat(reasonAfter(ErrorCode.NO_ERROR, utf8(repeated('a', limit + 1))))
                .contains(repeated('a', limit));
        softly.assertThat(reasonAfter(ErrorCode.NO_ERROR, utf8(repeated('a', limit - 2) + "가나")))
                .contains(repeated('a', limit - 2));
        softly.assertThat(reasonAfter(ErrorCode.NO_ERROR, utf8(repeated('가', limit))))
                .contains(repeated('가', limit / 3));
        softly.assertAll();
    }

    @Test
    void brokenUtf8BecomesReplacementCharactersWithinTheLimit() {
        final SoftAssertions softly = new SoftAssertions();
        final byte[] broken = new byte[4 * Endpoint.MAX_REASON_BYTES];
        Arrays.fill(broken, (byte) 0xFF);

        softly.assertThat(reasonAfter(ErrorCode.NO_ERROR, new byte[] {'a', (byte) 0xFF, 'b'}))
                .contains("a\uFFFDb");
        softly.assertThat(reasonAfter(ErrorCode.NO_ERROR, broken))
                .contains(repeated('\uFFFD', Endpoint.MAX_REASON_BYTES / 3));
        softly.assertAll();
    }

    @Test
    void anErrorCloseReplacesTheReasonOfTheEarlierClose() {
        final Endpoint client = clientWithPendingRequest();
        Drive.receive(client, Frames.close(ErrorCode.NO_ERROR, 1, utf8("first")));
        Drive.receive(client, Frames.close(ErrorCode.INTERNAL_ERROR, 0, utf8("second")));

        assertThat(EndpointCloseReasonFixture.closedReason(client).reason()).contains("second");
    }

    @Test
    void aPeerCloseThatDidNotEndTheConnectionLeavesNoReason() {
        final SoftAssertions softly = new SoftAssertions();
        final Endpoint closedFirst = clientWithPendingRequest();
        closedFirst.close(ErrorCode.NO_ERROR);
        Drive.receive(closedFirst, Frames.close(ErrorCode.NO_ERROR, 0, utf8("late")));
        softly.assertThat(EndpointCloseReasonFixture.closedReason(closedFirst).reason())
                .isEmpty();

        final Endpoint failed = clientWithPendingRequest();
        Drive.receive(failed, Frames.close(ErrorCode.NO_ERROR, 1, utf8("first")));
        Drive.receive(failed, HexFrames.bytes("0000001000020000000000000000000000000000"));
        softly.assertThat(EndpointCloseReasonFixture.closedReason(failed).reason())
                .isEmpty();

        final Endpoint cut = clientWithPendingRequest();
        Drive.receive(cut, Frames.close(ErrorCode.NO_ERROR, 1, utf8("first")));
        cut.disconnect();
        softly.assertThat(EndpointCloseReasonFixture.closedReason(cut).reason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aMalformedCloseHasNoReason() {
        final Endpoint server = EndpointCloseReasonFixture.openServer();

        Drive.receive(server, Frames.close(ErrorCode.NO_ERROR, 5, utf8("ignored")));

        assertThat(EndpointCloseReasonFixture.closedReason(server).reason()).isEmpty();
    }
}
