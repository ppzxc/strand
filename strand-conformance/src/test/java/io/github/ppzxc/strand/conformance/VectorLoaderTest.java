package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThatCode;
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
class VectorLoaderTest {

    static final String SETUP = "{\"role\":\"server\",\"established\":true}";
    static final String STEP = "{\"kind\":\"recv\",\"hex\":\"00ff\",\"send\":[],\"events\":[]}";
    static final String VALID_VECTOR = VectorLoaderCases.vector("a", "[\"req-a-b\"]", SETUP, "[" + STEP + "]");
    static final String RECV_STEP = "{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],\"events\":[]}";
    static final String MESSAGE_STEP =
            "{\"kind\":\"recv_message\",\"opcode\":\"binary\",\"hex\":\"00\",\"send\":[],\"events\":[]}";
    static final String PING_STEP = "{\"kind\":\"ping\",\"payload\":\"0102030405060708\",\"send\":[],\"events\":[]}";
    static final String AUTH_ACK_SEND =
            "{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[{\"type\":\"AUTH\",\"flags\":[\"ACK\"]}],\"events\":[]}";
    static final String AUTH_ACK_RECV = "{\"kind\":\"recv\","
            + "\"hex\":\"00000010 0005 01 00 0000000000000000 0000 0000\",\"send\":[],\"events\":[]}";
    static final String HELLO_ACK_STEP =
            "{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}],\"events\":[]}";

    @Test
    void rejectsServerAuthenticationDecisionForClientRole() {
        final String setup =
                "{\"role\":\"client\",\"established\":false," + "\"auth\":{\"decision\":\"transient_failure\"}}";
        final String invalid = VectorLoaderCases.file(VectorLoaderCases.vector(
                "client-auth-decision", "[\"req-auth-transient-failure-close-internal\"]", setup, "[" + STEP + "]"));

        assertThatThrownBy(() -> VectorLoader.parse("x.json", invalid))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContaining("setup.auth.decision");
    }

    @Test
    void rejectsCredentialLifetimeForClientRole() {
        final String setup = "{\"role\":\"client\",\"established\":false," + "\"auth\":{\"lifetime_seconds\":5}}";

        assertThatThrownBy(() -> VectorLoader.parse(
                        "x.json",
                        VectorLoaderCases.file(VectorLoaderCases.vector(
                                "client-auth-lifetime",
                                "[\"req-auth-expiry-close-no-error\"]",
                                setup,
                                "[" + STEP + "]"))))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContaining("setup.auth.lifetime_seconds");
    }

    @Test
    void rejectsCredentialNotificationBeforeTheAuthGateOpens() {
        final String setup = "{\"role\":\"server\",\"established\":false}";
        final String step = "{\"kind\":\"credential_expired\",\"send\":[],\"events\":[]}";

        assertThatThrownBy(() -> VectorLoader.parse(
                        "x.json",
                        VectorLoaderCases.file(VectorLoaderCases.vector(
                                "expiry-before-auth",
                                "[\"req-auth-expiry-close-no-error\"]",
                                setup,
                                "[" + step + "]"))))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContaining("AUTH 관문 통과 뒤");
    }

    @Test
    void rejectsInvalidNamedCancellationReferences() {
        final String setup = "{\"role\":\"client\",\"established\":false}";
        final String requestA = "{\"kind\":\"request\",\"type\":257,\"name\":\"same\",\"send\":[],\"events\":[]}";
        final String requestB = requestA;
        final String duplicate = VectorLoaderCases.file(VectorLoaderCases.vector(
                "duplicate",
                "[\"req-reset-local-cancel-before-write\"]",
                setup,
                "[" + requestA + "," + requestB + "]"));
        final String undeclared = VectorLoaderCases.file(VectorLoaderCases.vector(
                "undeclared",
                "[\"req-reset-local-cancel-before-write\"]",
                setup,
                "[{\"kind\":\"cancel\",\"request\":\"missing\",\"send\":[],\"events\":[]}]"));
        final String missingSelector = VectorLoaderCases.file(VectorLoaderCases.vector(
                "missing-selector",
                "[\"req-reset-local-cancel-before-write\"]",
                setup,
                "[{\"kind\":\"cancel\",\"send\":[],\"events\":[]}]"));
        final String ambiguous = VectorLoaderCases.file(
                VectorLoaderCases.vector(
                        "ambiguous",
                        "[\"req-reset-local-cancel-before-write\"]",
                        setup,
                        "[" + requestA
                                + ",{\"kind\":\"cancel\",\"request\":\"same\",\"stream_id\":\"1\",\"send\":[],\"events\":[]}]"));

        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> VectorLoader.parse("duplicate.json", duplicate))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContaining("유일");
            softly.assertThatThrownBy(() -> VectorLoader.parse("undeclared.json", undeclared))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContaining("선언");
            softly.assertThatThrownBy(() -> VectorLoader.parse("missing-selector.json", missingSelector))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContaining("stream_id 또는 request");
            softly.assertThatThrownBy(() -> VectorLoader.parse("ambiguous.json", ambiguous))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContaining("stream_id 또는 request");
        });
    }

    @Test
    void rejectsWriteLimitThatDoesNotStopInsideRequestFrame() {
        final String setup = "{\"role\":\"client\",\"established\":true}";
        final String step = "{\"kind\":\"request\",\"type\":256,\"payload\":\"abcd\","
                + "\"write_limit_bytes\":24,\"send\":[],\"events\":[]}";

        assertThatThrownBy(() -> VectorLoader.parse(
                        "write-limit.json",
                        VectorLoaderCases.file(VectorLoaderCases.vector(
                                "whole-frame-write-limit", "[\"req-write-partial\"]", setup, "[" + step + "]"))))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContaining("write_limit_bytes")
                .hasMessageContaining("프레임 크기보다 작아야");
    }

    @Test
    void writeLimitCountsEncodedRequestExtensionsAsPartOfTheFrame() {
        final String setup = "{\"role\":\"client\",\"established\":true}";
        final String step = "{\"kind\":\"request\",\"type\":256,\"extensions\":["
                + "{\"tag\":1,\"value\":\"0102\"}],\"write_limit_bytes\":24,\"send\":[],\"events\":[]}";

        assertThatCode(() -> VectorLoader.parse(
                        "extension-write-limit.json",
                        VectorLoaderCases.file(VectorLoaderCases.vector(
                                "partial-extension-write", "[\"req-write-partial\"]", setup, "[" + step + "]"))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsWhitespaceOnlyRequestName() {
        final String setup = "{\"role\":\"client\",\"established\":true}";
        final String step = "{\"kind\":\"request\",\"type\":256,\"name\":\"  \",\"send\":[],\"events\":[]}";

        assertThatThrownBy(() -> VectorLoader.parse(
                        "blank-name.json",
                        VectorLoaderCases.file(
                                VectorLoaderCases.vector("blank-name", "[\"req-cancel\"]", setup, "[" + step + "]"))))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContaining("name");
    }

    @Test
    void rejectsResultEventWithoutCertainty() {
        assertThatThrownBy(() -> VectorLoader.parse(
                        "x.json",
                        VectorLoaderCases.recvWithEvent(
                                "{\"event\":\"result\",\"stream_id\":\"1\",\"status\":\"OK\"}")))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContainingAll("필수 필드 누락", "certainty");
    }
}
