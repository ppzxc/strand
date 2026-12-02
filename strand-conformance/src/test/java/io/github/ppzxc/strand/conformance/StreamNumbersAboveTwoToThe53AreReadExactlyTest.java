package io.github.ppzxc.strand.conformance;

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
class StreamNumbersAboveTwoToThe53AreReadExactlyTest {

    @Test
    void streamNumbersAboveTwoToThe53AreReadExactly() {
        final String big = "9007199254740993";
        final String setup = "{\"role\":\"client\",\"established\":true,\"next_stream_id\":\"" + big + "\"}";
        final String steps = "[{\"kind\":\"respond\",\"stream_id\":\"" + big + "\",\"status\":\"OK\","
                + "\"send\":[{\"type\":\"RESET\",\"stream_id\":\"" + big + "\",\"error_code\":\"CANCEL\"}],"
                + "\"events\":[{\"event\":\"result\",\"stream_id\":\"" + big
                + "\",\"status\":\"OK\",\"certainty\":\"response\"}]}]";

        final ConformanceVector vector = VectorLoader.parse(
                        "x.json", VectorLoaderCases.file(VectorLoaderCases.vector("a", "[\"req-a-b\"]", setup, steps)))
                .get(0);

        final String setupStreamId = vector.setup().get("next_stream_id").getAsString();
        final String responseStreamId = vector.steps().get(0).get("stream_id").getAsString();
        final String sentStreamId = vector.steps()
                .get(0)
                .getAsJsonArray("send")
                .get(0)
                .getAsJsonObject()
                .get("stream_id")
                .getAsString();
        final String eventStreamId = vector.steps()
                .get(0)
                .getAsJsonArray("events")
                .get(0)
                .getAsJsonObject()
                .get("stream_id")
                .getAsString();
        assertSoftly(softly -> {
            softly.assertThat(setupStreamId).isEqualTo(big);
            softly.assertThat(responseStreamId).isEqualTo(big);
            softly.assertThat(sentStreamId).isEqualTo(big);
            softly.assertThat(eventStreamId).isEqualTo(big);
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsNumericStreamNumbers() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "step stream_id",
                VectorLoaderCases.fileWithStep("\"kind\":\"cancel\",\"stream_id\":1,\"send\":[],\"events\":[]"),
                "stream_id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "app frame stream_id",
                VectorLoaderCases.recvWithSend("{\"type\":256,\"stream_id\":1}"),
                "stream_id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "reset stream_id",
                VectorLoaderCases.recvWithSend("{\"type\":\"RESET\",\"stream_id\":1,\"error_code\":\"CANCEL\"}"),
                "stream_id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "control frame stream_id",
                VectorLoaderCases.recvWithSend("{\"type\":\"HELLO\",\"stream_id\":0}"),
                "stream_id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "event stream_id",
                VectorLoaderCases.recvWithEvent(
                        "{\"event\":\"result\",\"stream_id\":1,\"status\":\"OK\",\"certainty\":\"response\"}"),
                "stream_id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "on RESET",
                VectorLoaderCases.recvWithSend(
                        "{\"type\":\"RESET\",\"stream_id\":\"1\",\"error_code\":\"CANCEL\",\"last_stream_id\":\"0\"}"),
                "알 수 없는 필드",
                "last_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "leading zero",
                VectorLoaderCases.fileWithStep("\"kind\":\"cancel\",\"stream_id\":\"01\",\"send\":[],\"events\":[]"),
                "stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "signed",
                VectorLoaderCases.fileWithStep("\"kind\":\"cancel\",\"stream_id\":\"+1\",\"send\":[],\"events\":[]"),
                "stream_id"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsTopLevelViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected("higher format", "{\"format\":3,\"vectors\":[]}", "format"));
        tests.add(VectorLoaderCases.rejected("format 1", "{\"format\":1,\"vectors\":[]}", "format"));
        tests.add(VectorLoaderCases.rejected("zero format", "{\"format\":0,\"vectors\":[]}", "format"));
        tests.add(VectorLoaderCases.rejected("non-integer format", "{\"format\":\"2\",\"vectors\":[]}", "format"));
        tests.add(VectorLoaderCases.rejected("missing format", "{\"vectors\":[]}", "필수 필드 누락", "format"));
        tests.add(VectorLoaderCases.rejected("missing vectors", "{\"format\":2}", "필수 필드 누락", "vectors"));
        tests.add(VectorLoaderCases.rejected(
                "unknown top-level field", "{\"format\":2,\"vectors\":[],\"x\":1}", "알 수 없는 필드", "x"));
        tests.add(VectorLoaderCases.rejected("legacy top-level array", "[]", "객체"));
        tests.add(VectorLoaderCases.rejected("empty file", "  \n", "비어"));
        tests.add(VectorLoaderCases.rejected("syntax error", "{\"format\":", "JSON"));
        tests.add(VectorLoaderCases.rejected("trailing content", "{\"format\":2,\"vectors\":[]} []", "JSON"));
        tests.add(VectorLoaderCases.rejected(
                "duplicate json key", "{\"format\":2,\"format\":2,\"vectors\":[]}", "중복 키", "format"));
        tests.add(
                VectorLoaderCases.rejected("vector not an object", "{\"format\":2,\"vectors\":[\"a\"]}", "[0]", "객체"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsVectorViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "unknown vector field",
                VectorLoaderCases.file(
                        VectorLoaderTest.VALID_VECTOR.replace("\"id\":\"a\"", "\"id\":\"a\",\"result\":\"valid\"")),
                "알 수 없는 필드",
                "result",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing id",
                VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR.replace("\"id\":\"a\",", "")),
                "필수 필드 누락",
                "id"));
        tests.add(VectorLoaderCases.rejected(
                "missing description",
                VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR.replace("\"description\":\"d\",", "")),
                "필수 필드 누락",
                "description",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing requirements",
                VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR.replace("\"requirements\":[\"req-a-b\"],", "")),
                "필수 필드 누락",
                "requirements",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "leftover spec field",
                VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR.replace(
                        "\"requirements\"", "\"spec\":[\"3.4\"],\"requirements\"")),
                "spec",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing setup",
                VectorLoaderCases.file(
                        VectorLoaderTest.VALID_VECTOR.replace("\"setup\":" + VectorLoaderTest.SETUP + ",", "")),
                "필수 필드 누락",
                "setup",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing steps",
                VectorLoaderCases.file(VectorLoaderCases.vector("a", "[\"req-a-b\"]", VectorLoaderTest.SETUP, "[]")
                        .replace(",\"steps\":[]", "")),
                "필수 필드 누락",
                "steps",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "duplicate id in file",
                VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR, VectorLoaderTest.VALID_VECTOR),
                "id 중복",
                "a"));
        for (final String badId : new String[] {"", "A", "a_b", "-a", "a-", "a--b", "a b", "가"}) {
            tests.add(VectorLoaderCases.rejected(
                    "bad id '" + badId + "'",
                    VectorLoaderCases.file(VectorLoaderCases.vector(
                            badId, "[\"req-a-b\"]", VectorLoaderTest.SETUP, "[" + VectorLoaderTest.STEP + "]")),
                    "id"));
        }
        tests.add(VectorLoaderCases.rejected(
                "non-string id",
                VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR.replace("\"id\":\"a\"", "\"id\":1")),
                "id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "empty description",
                VectorLoaderCases.file(
                        VectorLoaderTest.VALID_VECTOR.replace("\"description\":\"d\"", "\"description\":\"\"")),
                "description",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "empty steps",
                VectorLoaderCases.file(VectorLoaderCases.vector("a", "[\"req-a-b\"]", VectorLoaderTest.SETUP, "[]")),
                "steps",
                "a"));
        for (final String bad : new String[] {
            "[]",
            "[3]",
            "[\"a-b\"]",
            "[\"req-\"]",
            "[\"req-A\"]",
            "[\"req-a_b\"]",
            "[\"req-a--b\"]",
            "[\"req-a\",\"req-a\"]"
        }) {
            tests.add(VectorLoaderCases.rejected(
                    "bad requirements " + bad,
                    VectorLoaderCases.file(VectorLoaderCases.withRequirements(bad)),
                    "requirements",
                    "a"));
        }
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsSetupViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "missing role", VectorLoaderCases.fileWithSetup("{\"established\":true}"), "role", "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing established", VectorLoaderCases.fileWithSetup("{\"role\":\"client\"}"), "established", "a"));
        tests.add(VectorLoaderCases.rejected(
                "unknown field",
                VectorLoaderCases.fileWithSetup("{\"role\":\"client\",\"established\":true,\"x\":1}"),
                "x",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "bad role", VectorLoaderCases.fileWithSetup("{\"role\":\"peer\",\"established\":true}"), "role", "a"));
        tests.add(VectorLoaderCases.rejected(
                "unknown hello param",
                VectorLoaderCases.fileWithSetup("{\"role\":\"client\",\"established\":true,\"local_hello\":{\"x\":1}}"),
                "x",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "unknown config item",
                VectorLoaderCases.fileWithSetup("{\"role\":\"client\",\"established\":true,\"config\":{\"x\":1}}"),
                "x",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "config out of range",
                VectorLoaderCases.fileWithSetup(
                        "{\"role\":\"client\",\"established\":true,\"config\":{\"ack_timeout_ms\":0}}"),
                "ack_timeout_ms",
                "a"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsStepViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "unknown step kind",
                VectorLoaderCases.fileWithStep("\"kind\":\"wait\",\"send\":[],\"events\":[]"),
                "kind",
                "wait",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing step kind", VectorLoaderCases.fileWithStep("\"send\":[],\"events\":[]"), "kind", "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing send",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"events\":[]"),
                "send",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "missing events",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[]"),
                "events",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "recv missing hex",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"send\":[],\"events\":[]"),
                "hex",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "unknown step field",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],\"events\":[],\"x\":1"),
                "x",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "field of another kind",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"ms\":1,\"send\":[],\"events\":[]"),
                "ms",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "request type below 256",
                VectorLoaderCases.fileWithStep("\"kind\":\"request\",\"type\":255,\"send\":[],\"events\":[]"),
                "type",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "respond bad status",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":\"NOPE\",\"send\":[],\"events\":[]"),
                "status",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "respond reserved status below 17",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":16,\"send\":[],\"events\":[]"),
                "status",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "close bad error code",
                VectorLoaderCases.fileWithStep("\"kind\":\"close\",\"error_code\":\"NOPE\",\"send\":[],\"events\":[]"),
                "error_code",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "advance zero",
                VectorLoaderCases.fileWithStep("\"kind\":\"advance\",\"ms\":0,\"send\":[],\"events\":[]"),
                "ms",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "disconnect unknown field",
                VectorLoaderCases.fileWithStep("\"kind\":\"disconnect\",\"ms\":1,\"send\":[],\"events\":[]"),
                "알 수 없는 필드",
                "ms"));
        tests.add(VectorLoaderCases.rejected(
                "disconnect missing events",
                VectorLoaderCases.fileWithStep("\"kind\":\"disconnect\",\"send\":[]"),
                "필수 필드 누락",
                "events"));
        tests.add(VectorLoaderCases.rejected(
                "stream_id above 2^63-1",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"cancel\",\"stream_id\":\"9223372036854775808\",\"send\":[],\"events\":[]"),
                "stream_id",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "send not an array",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":{},\"events\":[]"),
                "send",
                "a"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsBadHex() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "odd digits",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00f\",\"send\":[],\"events\":[]"),
                "홀수",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "non-hex char",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00zz\",\"send\":[],\"events\":[]"),
                "hex",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "uppercase",
                VectorLoaderCases.fileWithStep("\"kind\":\"recv\",\"hex\":\"00FF\",\"send\":[],\"events\":[]"),
                "대문자",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "odd digits in request payload",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"request\",\"type\":256,\"payload\":\"0\",\"send\":[],\"events\":[]"),
                "홀수",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "uppercase in extension value",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"request\",\"type\":256,\"extensions\":[{\"tag\":1,\"value\":\"0A\"}],\"send\":[],\"events\":[]"),
                "대문자",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "extension missing value",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"request\",\"type\":256,\"extensions\":[{\"tag\":1}],\"send\":[],\"events\":[]"),
                "value",
                "a"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsBadExpectations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "unknown frame type name", VectorLoaderCases.recvWithSend("{\"type\":\"PONG\"}"), "type", "a"));
        tests.add(VectorLoaderCases.rejected(
                "app frame type below 256",
                VectorLoaderCases.recvWithSend("{\"type\":3,\"stream_id\":\"1\"}"),
                "type",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "ping missing payload", VectorLoaderCases.recvWithSend("{\"type\":\"PING\"}"), "payload", "a"));
        tests.add(VectorLoaderCases.rejected(
                "ping short payload",
                VectorLoaderCases.recvWithSend("{\"type\":\"PING\",\"payload\":\"01\"}"),
                "payload",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "reset missing stream_id",
                VectorLoaderCases.recvWithSend("{\"type\":\"RESET\",\"error_code\":\"NO_ERROR\"}"),
                "stream_id",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "frame unknown field", VectorLoaderCases.recvWithSend("{\"type\":\"PREFACE\",\"x\":1}"), "x", "a"));
        tests.add(VectorLoaderCases.rejected(
                "unknown event", VectorLoaderCases.recvWithEvent("{\"event\":\"opened\"}"), "event", "a"));
        tests.add(VectorLoaderCases.rejected(
                "result event missing status",
                VectorLoaderCases.recvWithEvent(
                        "{\"event\":\"result\",\"stream_id\":\"1\",\"certainty\":\"response\"}"),
                "status",
                "a"));
        tests.add(VectorLoaderCases.rejected(
                "closed event unknown field",
                VectorLoaderCases.recvWithEvent("{\"event\":\"closed\",\"x\":1}"),
                "x",
                "a"));
        return VectorLoaderSamples.assertTests(tests);
    }
}
