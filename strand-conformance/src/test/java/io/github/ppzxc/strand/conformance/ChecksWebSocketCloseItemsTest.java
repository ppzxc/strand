package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

@NullMarked
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
@PolicyException(
        rule = "PMD.AvoidDuplicateLiterals",
        reason =
                "Each invalid-vector case keeps literal JSON fields and expected diagnostics independent from other cases.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class ChecksWebSocketCloseItemsTest {

    @TestFactory
    Stream<DynamicTest> checksWebSocketCloseItems() {
        final String close = "{\"type\":\"WEBSOCKET_CLOSE\",\"code\":1000}";
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(DynamicTest.dynamicTest(
                "accepted on websocket",
                () -> assertThat(VectorLoader.parse(
                                "x.json",
                                VectorLoaderSamples.fileWithTransportAndStep(
                                        "websocket", VectorLoaderDocuments.disconnectWithSend(close))))
                        .hasSize(1)));
        tests.add(VectorLoaderCases.rejected(
                "on tcp",
                VectorLoaderSamples.fileWithTransportAndStep("tcp", VectorLoaderDocuments.disconnectWithSend(close)),
                "tcp",
                "WEBSOCKET_CLOSE"));
        tests.add(VectorLoaderCases.rejected(
                "code other than 1000",
                VectorLoaderSamples.fileWithTransportAndStep(
                        "websocket", VectorLoaderDocuments.disconnectWithSend(close.replace("1000", "1001"))),
                "code"));
        tests.add(VectorLoaderCases.rejected(
                "missing code",
                VectorLoaderSamples.fileWithTransportAndStep(
                        "websocket", VectorLoaderDocuments.disconnectWithSend("{\"type\":\"WEBSOCKET_CLOSE\"}")),
                "필수 필드 누락",
                "code"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @Test
    void acceptsWebsocketMessagesAndTcpBytes() {
        final String text = VectorLoaderTest.MESSAGE_STEP.replace("binary", "text");
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            VectorLoaderSamples.fileWithTransportAndStep("websocket", VectorLoaderTest.MESSAGE_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json", VectorLoaderSamples.fileWithTransportAndStep("websocket", text)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json", VectorLoaderSamples.fileWithTransportAndStep("tcp", VectorLoaderTest.RECV_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            VectorLoaderSamples.fileWithTransportAndStep(
                                    "websocket", "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}")))
                    .hasSize(1);
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsNextStreamIdViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "zero", VectorLoaderSamples.clientSetupWith("\"next_stream_id\":\"0\""), "next_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "2^63", VectorLoaderSamples.setupWith("\"next_stream_id\":\"9223372036854775808\""), "next_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "number instead of string",
                VectorLoaderSamples.clientSetupWith("\"next_stream_id\":1"),
                "next_stream_id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "not decimal", VectorLoaderSamples.clientSetupWith("\"next_stream_id\":\"0x1\""), "next_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "leading zero", VectorLoaderSamples.clientSetupWith("\"next_stream_id\":\"01\""), "next_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "above 2^63-1",
                VectorLoaderSamples.clientSetupWith("\"next_stream_id\":\"9223372036854775809\""),
                "next_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "even for client",
                VectorLoaderSamples.clientSetupWith("\"next_stream_id\":\"2\""),
                "next_stream_id",
                "client",
                "홀수"));
        tests.add(VectorLoaderCases.rejected(
                "odd for server",
                VectorLoaderSamples.setupWith("\"next_stream_id\":\"3\""),
                "next_stream_id",
                "server",
                "짝수"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @Test
    void acceptsNextStreamIdAtTheBoundaries() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse(
                            "x.json", VectorLoaderSamples.clientSetupWith("\"next_stream_id\":\"1\"")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            VectorLoaderSamples.clientSetupWith("\"next_stream_id\":\"9223372036854775807\"")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", VectorLoaderSamples.setupWith("\"next_stream_id\":\"2\"")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json", VectorLoaderSamples.setupWith("\"next_stream_id\":\"9223372036854775806\"")))
                    .hasSize(1);
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsKnownTypesViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "below 256", VectorLoaderSamples.setupWith("\"known_types\":[256,255]"), "known_types"));
        tests.add(VectorLoaderCases.rejected(
                "above u16", VectorLoaderSamples.setupWith("\"known_types\":[65536]"), "known_types"));
        tests.add(VectorLoaderCases.rejected(
                "non-integer element", VectorLoaderSamples.setupWith("\"known_types\":[256.5]"), "known_types"));
        tests.add(VectorLoaderCases.rejected(
                "string element", VectorLoaderSamples.setupWith("\"known_types\":[\"256\"]"), "known_types"));
        tests.add(VectorLoaderCases.rejected(
                "not an array", VectorLoaderSamples.setupWith("\"known_types\":256"), "known_types", "배열"));
        tests.add(VectorLoaderCases.rejected(
                "duplicate",
                VectorLoaderSamples.setupWith("\"known_types\":[256,257,256]"),
                "known_types",
                "중복",
                "256"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @Test
    void acceptsKnownTypes() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse("x.json", VectorLoaderSamples.setupWith("\"known_types\":[]")))
                    .hasSize(1);
            softly.assertThat(
                            VectorLoader.parse("x.json", VectorLoaderSamples.setupWith("\"known_types\":[256,65535]")))
                    .hasSize(1);
        });
    }

    @Test
    void jsonBlocksAreFoundWithLfAndCrlfLineEndings() {
        final String lineFeedDocument = "text\n```json\n{\"a\":1}\n```\nmore\n```json\n[2]\n```\n";

        assertSoftly(softly -> {
            softly.assertThat(VectorLoaderDocuments.jsonBlocks(lineFeedDocument))
                    .containsExactly("{\"a\":1}", "[2]");
            softly.assertThat(VectorLoaderDocuments.jsonBlocks(lineFeedDocument.replace("\n", "\r\n")))
                    .containsExactly("{\"a\":1}", "[2]");
        });
    }

    @Test
    void jsonExamplesInTheFormatDocumentPassTheLoader() throws IOException {
        final List<String> blocks = VectorLoaderDocuments.jsonBlocks(VectorLoaderDocuments.formatDocument());
        assertSoftly(softly -> {
            for (int i = 0; i < blocks.size(); i++) {
                softly.assertThat(VectorLoader.parse("doc-example-" + (i + 1) + ".json", blocks.get(i)))
                        .isNotEmpty();
            }
            softly.assertThat(blocks).hasSizeGreaterThanOrEqualTo(4);
        });
    }
}
