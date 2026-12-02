package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason =
                "Each invalid-vector case keeps literal JSON fields and expected diagnostics independent from other cases.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class RejectsResultEventWithUnknownCertaintyTest {

    @Test
    void rejectsResultEventWithUnknownCertainty() {
        assertThatThrownBy(
                        () -> VectorLoader.parse(
                                "x.json",
                                VectorLoaderCases.recvWithEvent(
                                        "{\"event\":\"result\",\"stream_id\":\"1\",\"status\":\"OK\",\"certainty\":\"maybe\"}")))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContainingAll("certainty", "maybe");
    }

    @Test
    void rejectsAResultWithoutStreamIdThatIsNotAnUnavailableNotProcessed() {
        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> VectorLoader.parse(
                            "x.json",
                            VectorLoaderCases.recvWithEvent(
                                    "{\"event\":\"result\",\"status\":\"OK\",\"certainty\":\"not_processed\"}")))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContainingAll("status", "UNAVAILABLE");
            softly.assertThatThrownBy(() -> VectorLoader.parse(
                            "x.json",
                            VectorLoaderCases.recvWithEvent(
                                    "{\"event\":\"result\",\"status\":\"UNAVAILABLE\",\"certainty\":\"unknown\"}")))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContainingAll("certainty", "not_processed");
        });
    }

    @Test
    void acceptsEveryCertaintyValueAndAResultWithoutStreamId() {
        assertSoftly(softly -> {
            for (final String certainty : new String[] {"response", "not_processed", "unknown"}) {
                softly.assertThat(VectorLoader.parse(
                                "x.json",
                                VectorLoaderCases.recvWithEvent(
                                        "{\"event\":\"result\",\"stream_id\":\"1\",\"status\":\"OK\",\"certainty\":\""
                                                + certainty + "\"}")))
                        .hasSize(1);
            }
            softly.assertThat(
                            VectorLoader.parse(
                                    "x.json",
                                    VectorLoaderCases.recvWithEvent(
                                            "{\"event\":\"result\",\"status\":\"UNAVAILABLE\",\"certainty\":\"not_processed\"}")))
                    .hasSize(1);
        });
    }

    @Test
    void acceptsQueuedRequestOutcomesWithoutStreamId() {
        assertSoftly(softly -> {
            for (final String status : new String[] {"UNAVAILABLE", "CANCELLED", "DEADLINE_EXCEEDED"}) {
                softly.assertThat(VectorLoader.parse(
                                "x.json",
                                VectorLoaderCases.recvWithEvent("{\"event\":\"result\",\"status\":\"" + status
                                        + "\",\"certainty\":\"not_processed\"}")))
                        .as(status)
                        .hasSize(1);
                softly.assertThatThrownBy(() -> VectorLoader.parse(
                                "x.json",
                                VectorLoaderCases.recvWithEvent("{\"event\":\"result\",\"status\":\"" + status
                                        + "\",\"certainty\":\"unknown\"}")))
                        .as(status)
                        .isInstanceOf(InvalidVectorException.class)
                        .hasMessageContainingAll("certainty", "not_processed");
            }
        });
    }

    @Test
    void requestStepMayCarryAPositiveDeadline() {
        final String step = "\"kind\":\"request\",\"type\":257,\"deadline_ms\":100,\"send\":[],\"events\":[]";
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse("x.json", VectorLoaderCases.fileWithStep(step)))
                    .hasSize(1);
            softly.assertThatThrownBy(() ->
                            VectorLoader.parse("x.json", VectorLoaderCases.fileWithStep(step.replace("100", "0"))))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContaining("deadline_ms");
        });
    }

    @Test
    void requirementsIsARequiredListOfRequirementIds() {
        final ConformanceVector vector = VectorLoader.parse(
                        "x.json",
                        VectorLoaderCases.file(VectorLoaderCases.withRequirements("[\"req-a-b\",\"req-c-send\"]")))
                .get(0);
        assertSoftly(softly -> {
            softly.assertThat(vector.requirements()).containsExactly("req-a-b", "req-c-send");
            softly.assertThatThrownBy(() -> vector.requirements().add("x"))
                    .isInstanceOf(UnsupportedOperationException.class);
        });
    }

    @Test
    void optionalFieldsMayBeOmitted() {

        final String steps = "[" + VectorLoaderTest.STEP
                + ",{\"kind\":\"request\",\"type\":256,\"send\":[{\"type\":\"PREFACE\"},{\"type\":\"HELLO\"},"
                + "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"},"
                + "{\"type\":\"RESET\",\"stream_id\":\"1\",\"error_code\":\"CANCEL\"},"
                + "{\"type\":256,\"stream_id\":\"1\"}],\"events\":[]},"
                + "{\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":\"OK\",\"send\":[],\"events\":[]}]";

        assertThat(VectorLoader.parse(
                        "x.json",
                        VectorLoaderCases.file(
                                VectorLoaderCases.vector("a", "[\"req-a-b\"]", VectorLoaderTest.SETUP, steps))))
                .hasSize(1);
    }

    @Test
    void acceptsOptionalFieldsWhenPresent() {
        final String setup = "{\"role\":\"client\",\"established\":true,"
                + "\"local_hello\":{\"max_frame_size\":16384,\"max_concurrent_streams\":1,\"capabilities\":0},"
                + "\"peer_hello\":{},\"config\":{\"ack_timeout_ms\":5000},"
                + "\"transport\":\"tcp\",\"next_stream_id\":\"1\",\"known_types\":[256,257]}";
        final String steps = "["
                + "{\"kind\":\"request\",\"type\":257,\"extensions\":[{\"tag\":1,\"value\":\"0a\"}],\"payload\":\"0b\","
                + "\"send\":[{\"type\":\"PREFACE\"},{\"type\":257,\"stream_id\":\"1\","
                + "\"status\":17,\"extensions\":[{\"tag\":1,\"value\":\"\"}],\"payload\":\"\"},"
                + "{\"type\":\"HELLO\",\"flags\":[\"ACK\"],\"stream_id\":\"0\",\"params\":{\"max_frame_size\":1}},"
                + "{\"type\":\"CLOSE\",\"stream_id\":\"0\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"},"
                + "{\"type\":\"RESET\",\"stream_id\":\"1\",\"error_code\":8}],"
                + "\"events\":[{\"event\":\"request_received\",\"stream_id\":\"1\",\"type\":257},"
                + "{\"event\":\"result\",\"stream_id\":\"1\",\"status\":\"OK\",\"certainty\":\"response\"},{\"event\":\"closed\"}]},"
                + "{\"kind\":\"respond\",\"stream_id\":\"9007199254740993\",\"status\":\"INTERNAL\",\"send\":[],\"events\":[]},"
                + "{\"kind\":\"cancel\",\"stream_id\":\"1\",\"send\":[],\"events\":[]},"
                + "{\"kind\":\"close\",\"error_code\":\"NO_ERROR\",\"send\":[],\"events\":[]},"
                + "{\"kind\":\"advance\",\"ms\":1,\"send\":[],\"events\":[]},"
                + "{\"kind\":\"ping\",\"payload\":\"0102030405060708\",\"send\":[],\"events\":[]},"
                + "{\"kind\":\"disconnect\",\"send\":[],\"events\":[{\"event\":\"closed\"}]}]";

        assertThat(VectorLoader.parse(
                        "x.json",
                        VectorLoaderCases.file(
                                VectorLoaderCases.vector("a", "[\"req-a-b\",\"req-c-send\"]", setup, steps))))
                .hasSize(1);
    }
}
