package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.PolicyException;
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
class RejectsPingStepViolationsTest {

    @TestFactory
    Stream<DynamicTest> rejectsPingStepViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "ping step missing payload",
                VectorLoaderCases.fileWithStep("\"kind\":\"ping\",\"send\":[],\"events\":[]"),
                "필수 필드 누락",
                "payload"));
        for (final String payload :
                new String[] {"0102", "010203040506070809", "010203040506070A", "01020304 05060708"}) {
            tests.add(VectorLoaderCases.rejected(
                    "ping step payload '" + payload + "'",
                    VectorLoaderCases.fileWithStep(
                            "\"kind\":\"ping\",\"payload\":\"" + payload + "\",\"send\":[],\"events\":[]"),
                    "payload"));
        }
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsPingStepBeforeTheAuthGateOpens() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "ping as first step before establishment",
                VectorLoaderSamples.fileWithEstablished(false, VectorLoaderTest.PING_STEP),
                "ping",
                "AUTH"));
        tests.add(VectorLoaderCases.rejected(
                "server ping after only the HELLO ACK",
                VectorLoaderSamples.fileWithEstablished(
                        false, VectorLoaderTest.HELLO_ACK_STEP, VectorLoaderTest.PING_STEP),
                "steps[1]",
                "AUTH"));
        tests.add(VectorLoaderCases.rejected(
                "server ping before the AUTH(ACK) step",
                VectorLoaderSamples.fileWithEstablished(
                        false, VectorLoaderTest.RECV_STEP, VectorLoaderTest.PING_STEP, VectorLoaderTest.AUTH_ACK_SEND),
                "steps[1]",
                "AUTH"));
        tests.add(VectorLoaderCases.rejected(
                "client ping before AUTH(ACK) arrives",
                VectorLoaderDocuments.fileWithRole(
                        "client",
                        false,
                        VectorLoaderTest.RECV_STEP,
                        VectorLoaderTest.PING_STEP,
                        VectorLoaderTest.AUTH_ACK_RECV),
                "steps[1]",
                "AUTH"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @Test
    void acceptsPingStepAfterTheAuthGateOpensOrWhenEstablished() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            VectorLoaderSamples.fileWithEstablished(
                                    false, VectorLoaderTest.AUTH_ACK_SEND, VectorLoaderTest.PING_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            VectorLoaderDocuments.fileWithRole(
                                    "client", false, VectorLoaderTest.AUTH_ACK_RECV, VectorLoaderTest.PING_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json", VectorLoaderSamples.fileWithEstablished(true, VectorLoaderTest.PING_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json", VectorLoaderSamples.fileWithEstablished(false, VectorLoaderTest.RECV_STEP)))
                    .hasSize(1);
        });
    }

    @Test
    void acceptsSetupAuthAndTheAuthTimeout() {
        assertSoftly(softly -> {
            for (final String auth : new String[] {
                "{}",
                "{\"mechanism\":\"PLAIN\"}",
                "{\"credentials\":\"0075736572\"}",
                "{\"mechanism\":\"PLAIN\",\"credentials\":\"00 75 73 65 72 00 70 77\"}",
                "{\"mechanism\":\"X-A_1\",\"credentials\":\"\"}",
                "{\"mechanism\":\"ABCDEFGHIJKLMNOPQRST\"}"
            }) {
                softly.assertThat(VectorLoader.parse("x.json", VectorLoaderSamples.setupWith("\"auth\":" + auth)))
                        .hasSize(1);
            }
            softly.assertThat(VectorLoader.parse(
                            "x.json", VectorLoaderSamples.setupWith("\"config\":{\"auth_timeout_ms\":1000}")))
                    .hasSize(1);
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsSetupAuthViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "auth not an object", VectorLoaderSamples.setupWith("\"auth\":\"PLAIN\""), "auth", "객체"));
        tests.add(VectorLoaderCases.rejected(
                "auth unknown field",
                VectorLoaderSamples.setupWith("\"auth\":{\"user\":\"x\"}"),
                "auth",
                "알 수 없는 필드",
                "user"));
        tests.add(VectorLoaderCases.rejected(
                "empty mechanism", VectorLoaderSamples.setupWith("\"auth\":{\"mechanism\":\"\"}"), "auth.mechanism"));
        tests.add(VectorLoaderCases.rejected(
                "lowercase mechanism",
                VectorLoaderSamples.setupWith("\"auth\":{\"mechanism\":\"plain\"}"),
                "auth.mechanism",
                "plain"));
        tests.add(VectorLoaderCases.rejected(
                "space in mechanism",
                VectorLoaderSamples.setupWith("\"auth\":{\"mechanism\":\"A B\"}"),
                "auth.mechanism"));
        tests.add(VectorLoaderCases.rejected(
                "21 character mechanism",
                VectorLoaderSamples.setupWith("\"auth\":{\"mechanism\":\"ABCDEFGHIJKLMNOPQRSTU\"}"),
                "auth.mechanism",
                "20"));
        tests.add(VectorLoaderCases.rejected(
                "numeric mechanism", VectorLoaderSamples.setupWith("\"auth\":{\"mechanism\":1}"), "auth.mechanism"));
        tests.add(VectorLoaderCases.rejected(
                "odd credentials hex",
                VectorLoaderSamples.setupWith("\"auth\":{\"credentials\":\"0\"}"),
                "auth.credentials",
                "홀수"));
        tests.add(VectorLoaderCases.rejected(
                "uppercase credentials hex",
                VectorLoaderSamples.setupWith("\"auth\":{\"credentials\":\"0A\"}"),
                "auth.credentials",
                "대문자"));
        tests.add(VectorLoaderCases.rejected(
                "zero auth timeout",
                VectorLoaderSamples.setupWith("\"config\":{\"auth_timeout_ms\":0}"),
                "config.auth_timeout_ms"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @Test
    void acceptsAuthItemsInSend() {
        for (final String frame : new String[] {
            "\"mechanism\":\"PLAIN\"",
            "\"mechanism\":\"PLAIN\",\"credentials\":\"0075\"",
            "\"mechanism\":\"ANONYMOUS\",\"credentials\":\"\",\"stream_id\":\"0\",\"flags\":[]",
            "\"flags\":[\"ACK\"]",
            "\"flags\":[\"ACK\"],\"params\":{}",
            "\"flags\":[\"ACK\"],\"params\":{\"credential_lifetime\":4294967295}"
        }) {
            assertThat(VectorLoader.parse("x.json", VectorLoaderDocuments.authFrame(frame)))
                    .as(frame)
                    .hasSize(1);
        }
    }

    @TestFactory
    Stream<DynamicTest> rejectsAuthItemViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(
                VectorLoaderCases.rejected("AUTH without mechanism", VectorLoaderDocuments.authFrame(""), "mechanism"));
        tests.add(VectorLoaderCases.rejected(
                "AUTH with credentials only", VectorLoaderDocuments.authFrame("\"credentials\":\"00\""), "mechanism"));
        tests.add(VectorLoaderCases.rejected(
                "AUTH with params",
                VectorLoaderDocuments.authFrame("\"mechanism\":\"PLAIN\",\"params\":{}"),
                "params",
                "ACK"));
        tests.add(VectorLoaderCases.rejected(
                "AUTH(ACK) with mechanism",
                VectorLoaderDocuments.authFrame("\"flags\":[\"ACK\"],\"mechanism\":\"PLAIN\""),
                "mechanism",
                "ACK"));
        tests.add(VectorLoaderCases.rejected(
                "AUTH(ACK) with credentials",
                VectorLoaderDocuments.authFrame("\"flags\":[\"ACK\"],\"credentials\":\"00\""),
                "credentials",
                "ACK"));
        tests.add(VectorLoaderCases.rejected(
                "lowercase mechanism",
                VectorLoaderDocuments.authFrame("\"mechanism\":\"plain\""),
                "mechanism",
                "plain"));
        tests.add(VectorLoaderCases.rejected(
                "nonzero stream_id",
                VectorLoaderDocuments.authFrame("\"mechanism\":\"PLAIN\",\"stream_id\":\"1\""),
                "stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "unknown identifier name",
                VectorLoaderDocuments.authFrame("\"flags\":[\"ACK\"],\"params\":{\"lifetime\":1}"),
                "params",
                "알 수 없는 필드",
                "lifetime"));
        tests.add(VectorLoaderCases.rejected(
                "lifetime above u32",
                VectorLoaderDocuments.authFrame("\"flags\":[\"ACK\"],\"params\":{\"credential_lifetime\":4294967296}"),
                "credential_lifetime"));
        tests.add(VectorLoaderCases.rejected(
                "lifetime as string",
                VectorLoaderDocuments.authFrame("\"flags\":[\"ACK\"],\"params\":{\"credential_lifetime\":\"1\"}"),
                "credential_lifetime"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsTransportViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "unknown transport", VectorLoaderSamples.setupWith("\"transport\":\"udp\""), "transport"));
        tests.add(VectorLoaderCases.rejected(
                "recv step on websocket",
                VectorLoaderSamples.fileWithTransportAndStep("websocket", VectorLoaderTest.RECV_STEP),
                "websocket",
                "recv"));
        tests.add(VectorLoaderCases.rejected(
                "recv_message step on explicit tcp",
                VectorLoaderSamples.fileWithTransportAndStep("tcp", VectorLoaderTest.MESSAGE_STEP),
                "tcp",
                "recv_message"));
        tests.add(VectorLoaderCases.rejected(
                "recv_message step on default transport",
                VectorLoaderCases.file(VectorLoaderCases.vector(
                        "a", "[\"req-a-b\"]", VectorLoaderTest.SETUP, "[" + VectorLoaderTest.MESSAGE_STEP + "]")),
                "tcp",
                "recv_message"));
        tests.add(VectorLoaderCases.rejected(
                "recv_message bad opcode",
                VectorLoaderSamples.fileWithTransportAndStep(
                        "websocket", VectorLoaderTest.MESSAGE_STEP.replace("\"binary\"", "\"ping\"")),
                "opcode"));
        tests.add(VectorLoaderCases.rejected(
                "recv_message missing opcode",
                VectorLoaderSamples.fileWithTransportAndStep(
                        "websocket", VectorLoaderTest.MESSAGE_STEP.replace("\"opcode\":\"binary\",", "")),
                "필수 필드 누락",
                "opcode"));
        tests.add(VectorLoaderCases.rejected(
                "recv_message odd hex",
                VectorLoaderSamples.fileWithTransportAndStep(
                        "websocket", VectorLoaderTest.MESSAGE_STEP.replace("\"00\"", "\"0\"")),
                "홀수"));
        return VectorLoaderSamples.assertTests(tests);
    }
}
