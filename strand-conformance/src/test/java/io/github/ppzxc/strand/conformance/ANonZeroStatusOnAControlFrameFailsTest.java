package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.OutboundMessage;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason =
                "Repeated zero-valued hex fields stay literal so each frame fixture remains an independent byte oracle.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class ANonZeroStatusOnAControlFrameFailsTest {

    @Test
    void aNonZeroStatusOnAControlFrameFails() throws ReflectiveOperationException {
        final String ping =
                VectorRunnerSamples.frameHex("00000018", "0002", "01", "0000000000000000", "0000", "0102030405060708");

        assertThat(VectorRunnerSamples.sentOnce(true, ping))
                .singleElement()
                .asString()
                .endsWith(" sent_status=1");
    }

    @Test
    void aNonZeroReservedOrStatusOnAnUnreadableFrameFails() throws ReflectiveOperationException {
        final String truncatedClose =
                VectorRunnerSamples.frameHex("00000010", "0003", "02", "0000000000000000", "0001", "");

        assertThat(VectorRunnerSamples.sentOnce(true, truncatedClose))
                .singleElement()
                .asString()
                .contains("reserved=0x0001")
                .contains("sent_status=2");
    }

    @Test
    void aNonZeroStatusOnARequestFrameFailsButAResponseStatusIsStillCompared() throws ReflectiveOperationException {
        final String request = VectorRunnerSamples.frameHex("00000010", "0100", "01", "0000000000000001", "0000", "");
        final String okResponse =
                VectorRunnerSamples.frameHex("00000010", "0100", "00", "0000000000000002", "0000", "");
        final List<String> sentRequest = VectorRunnerSamples.sentOnce(true, request);
        final List<String> sentResponse = VectorRunnerSamples.sentOnce(true, okResponse);

        assertSoftly(softly -> {
            softly.assertThat(sentRequest).singleElement().asString().endsWith(" sent_status=1");
            softly.assertThat(sentResponse)
                    .containsExactly(
                            VectorRunnerSamples.expectedOf("{\"type\":256,\"stream_id\":\"2\",\"status\":\"OK\"}"));
        });
    }

    @Test
    void aCloseReasonIsNotComparedWhenTheVectorOmitsIt() throws ReflectiveOperationException {
        final List<String> reasonPresent =
                VectorRunnerSamples.closeWithReason("616263", VectorRunnerSamples.expectedClose(""));
        final List<String> reasonAbsent =
                VectorRunnerSamples.closeWithReason("", VectorRunnerSamples.expectedClose(""));
        final List<String> expected = VectorRunnerSamples.expectedCloseRendered("");

        assertSoftly(softly -> {
            softly.assertThat(reasonPresent).isEqualTo(expected);
            softly.assertThat(reasonAbsent).isEqualTo(expected);
        });
    }

    @Test
    void aCloseReasonTheVectorListsIsComparedByTheByte() throws ReflectiveOperationException {
        final String listed = ",\"reason\":\"abc\"";
        final List<String> matching =
                VectorRunnerSamples.closeWithReason("616263", VectorRunnerSamples.expectedClose(listed));
        final List<String> differing =
                VectorRunnerSamples.closeWithReason("616264", VectorRunnerSamples.expectedClose(listed));
        final List<String> absent = VectorRunnerSamples.closeWithReason("", VectorRunnerSamples.expectedClose(listed));
        final List<String> expected = VectorRunnerSamples.expectedCloseRendered(listed);

        assertSoftly(softly -> {
            softly.assertThat(matching).isEqualTo(expected);
            softly.assertThat(differing).isNotEqualTo(expected);
            softly.assertThat(absent).isNotEqualTo(expected);
        });
    }

    @Test
    void anEmptyListedCloseReasonFailsWhenTheEndpointExplained() throws ReflectiveOperationException {
        final String empty = ",\"reason\":\"\"";
        final List<String> absent = VectorRunnerSamples.closeWithReason("", VectorRunnerSamples.expectedClose(empty));
        final List<String> present =
                VectorRunnerSamples.closeWithReason("616263", VectorRunnerSamples.expectedClose(empty));
        final List<String> expected = VectorRunnerSamples.expectedCloseRendered(empty);

        assertSoftly(softly -> {
            softly.assertThat(absent).isEqualTo(expected);
            softly.assertThat(present).isNotEqualTo(expected);
        });
    }

    @Test
    void theListedReasonFollowsItsEntryEvenAfterOtherFramesAndMessages() throws ReflectiveOperationException {
        final String ping =
                VectorRunnerSamples.frameHex("00000018", "0002", "00", "0000000000000000", "0000", "0102030405060708");
        final String close = VectorRunnerSamples.frameHex(
                "0000001f", "0003", "00", "0000000000000000", "0000", VectorRunnerTest.NO_ERROR_PAYLOAD + "616263");
        final VectorRunner runner =
                new VectorRunner(true, true, Endpoint.client(EndpointConfig.defaults()), OptionalLong.empty());
        final List<OutboundMessage> messages = Arrays.asList(
                VectorRunnerSamples.messageOf(Bytes.fromHex(ping)),
                VectorRunnerSamples.messageOf(Bytes.fromHex(close)));
        final String expected = "[" + VectorRunnerTest.PING_EXPECTED + ","
                + "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"abc\"}]";

        final List<String> actual = FrameDescribe.comparable(
                runner.describeMessages(messages, false),
                JsonParser.parseString(expected).getAsJsonArray());

        assertSoftly(softly -> {
            softly.assertThat(actual.get(0)).doesNotContain("reason");
            softly.assertThat(actual.get(1)).endsWith("reason=616263");
        });
    }

    @Test
    void aServerRunnerTreatsItsOwnEvenStreamAsARequestAndOddAsAResponse() throws ReflectiveOperationException {
        final String ownRequest =
                VectorRunnerSamples.frameHex("00000010", "0100", "01", "0000000000000002", "0000", "");
        final String peerResponse =
                VectorRunnerSamples.frameHex("00000010", "0100", "00", "0000000000000001", "0000", "");
        final List<String> ownRequestOutput = VectorRunnerSamples.sentOnce(false, ownRequest);
        final List<String> peerOutput = VectorRunnerSamples.sentOnce(false, peerResponse);

        assertSoftly(softly -> {
            softly.assertThat(ownRequestOutput).singleElement().asString().endsWith(" sent_status=1");
            softly.assertThat(peerOutput)
                    .containsExactly(
                            VectorRunnerSamples.expectedOf("{\"type\":256,\"stream_id\":\"1\",\"status\":\"OK\"}"));
        });
    }
}
