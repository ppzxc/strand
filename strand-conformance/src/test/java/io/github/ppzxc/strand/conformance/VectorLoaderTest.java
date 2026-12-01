package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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
class VectorLoaderTest {

    private static final String SETUP = "{\"role\":\"server\",\"established\":true}";
    private static final String STEP = "{\"kind\":\"recv\",\"hex\":\"00ff\",\"send\":[],\"events\":[]}";
    private static final String VALID_VECTOR = vector("a", "[\"req-a-b\"]", SETUP, "[" + STEP + "]");
    private static final String RECV_STEP = "{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],\"events\":[]}";
    private static final String MESSAGE_STEP =
            "{\"kind\":\"recv_message\",\"opcode\":\"binary\",\"hex\":\"00\",\"send\":[],\"events\":[]}";
    private static final String PING_STEP =
            "{\"kind\":\"ping\",\"payload\":\"0102030405060708\",\"send\":[],\"events\":[]}";
    private static final String AUTH_ACK_SEND =
            "{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[{\"type\":\"AUTH\",\"flags\":[\"ACK\"]}],\"events\":[]}";
    private static final String AUTH_ACK_RECV = "{\"kind\":\"recv\","
            + "\"hex\":\"00000010 0005 01 00 0000000000000000 0000 0000\",\"send\":[],\"events\":[]}";
    private static final String HELLO_ACK_STEP =
            "{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}],\"events\":[]}";

    private static String vector(
            final String vectorId, final String requirements, final String setup, final String steps) {
        return "{\"id\":\"" + vectorId + "\",\"description\":\"d\",\"requirements\":" + requirements + ",\"setup\":"
                + setup + ",\"steps\":" + steps + "}";
    }

    private static String file(final String... vectors) {
        return "{\"format\":2,\"vectors\":[" + String.join(",", vectors) + "]}";
    }

    @Test
    void rejectsServerAuthenticationDecisionForClientRole() {
        final String setup =
                "{\"role\":\"client\",\"established\":false," + "\"auth\":{\"decision\":\"transient_failure\"}}";
        final String invalid = file(vector(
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
                        file(vector(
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
                        file(vector(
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
        final String duplicate = file(vector(
                "duplicate",
                "[\"req-reset-local-cancel-before-write\"]",
                setup,
                "[" + requestA + "," + requestB + "]"));
        final String undeclared = file(vector(
                "undeclared",
                "[\"req-reset-local-cancel-before-write\"]",
                setup,
                "[{\"kind\":\"cancel\",\"request\":\"missing\",\"send\":[],\"events\":[]}]"));
        final String missingSelector = file(vector(
                "missing-selector",
                "[\"req-reset-local-cancel-before-write\"]",
                setup,
                "[{\"kind\":\"cancel\",\"send\":[],\"events\":[]}]"));
        final String ambiguous = file(
                vector(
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
                        file(vector("whole-frame-write-limit", "[\"req-write-partial\"]", setup, "[" + step + "]"))))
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
                        file(vector("partial-extension-write", "[\"req-write-partial\"]", setup, "[" + step + "]"))))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsWhitespaceOnlyRequestName() {
        final String setup = "{\"role\":\"client\",\"established\":true}";
        final String step = "{\"kind\":\"request\",\"type\":256,\"name\":\"  \",\"send\":[],\"events\":[]}";

        assertThatThrownBy(() -> VectorLoader.parse(
                        "blank-name.json", file(vector("blank-name", "[\"req-cancel\"]", setup, "[" + step + "]"))))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContaining("name");
    }

    private static String fileWithStep(final String stepFields) {
        return file(vector("a", "[\"req-a-b\"]", SETUP, "[{" + stepFields + "}]"));
    }

    private static String fileWithSetup(final String setup) {
        return file(vector("a", "[\"req-a-b\"]", setup, "[" + STEP + "]"));
    }

    private static String recvWithSend(final String frame) {
        return fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[" + frame + "],\"events\":[]");
    }

    private static String recvWithEvent(final String event) {
        return fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],\"events\":[" + event + "]");
    }

    @Test
    void rejectsResultEventWithoutCertainty() {
        assertThatThrownBy(() -> VectorLoader.parse(
                        "x.json", recvWithEvent("{\"event\":\"result\",\"stream_id\":\"1\",\"status\":\"OK\"}")))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContainingAll("필수 필드 누락", "certainty");
    }

    @Test
    void rejectsResultEventWithUnknownCertainty() {
        assertThatThrownBy(
                        () -> VectorLoader.parse(
                                "x.json",
                                recvWithEvent(
                                        "{\"event\":\"result\",\"stream_id\":\"1\",\"status\":\"OK\",\"certainty\":\"maybe\"}")))
                .isInstanceOf(InvalidVectorException.class)
                .hasMessageContainingAll("certainty", "maybe");
    }

    @Test
    void rejectsAResultWithoutStreamIdThatIsNotAnUnavailableNotProcessed() {
        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> VectorLoader.parse(
                            "x.json",
                            recvWithEvent("{\"event\":\"result\",\"status\":\"OK\",\"certainty\":\"not_processed\"}")))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContainingAll("status", "UNAVAILABLE");
            softly.assertThatThrownBy(() -> VectorLoader.parse(
                            "x.json",
                            recvWithEvent(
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
                                recvWithEvent(
                                        "{\"event\":\"result\",\"stream_id\":\"1\",\"status\":\"OK\",\"certainty\":\""
                                                + certainty + "\"}")))
                        .hasSize(1);
            }
            softly.assertThat(
                            VectorLoader.parse(
                                    "x.json",
                                    recvWithEvent(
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
                                recvWithEvent("{\"event\":\"result\",\"status\":\"" + status
                                        + "\",\"certainty\":\"not_processed\"}")))
                        .as(status)
                        .hasSize(1);
                softly.assertThatThrownBy(() -> VectorLoader.parse(
                                "x.json",
                                recvWithEvent("{\"event\":\"result\",\"status\":\"" + status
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
            softly.assertThat(VectorLoader.parse("x.json", fileWithStep(step))).hasSize(1);
            softly.assertThatThrownBy(() -> VectorLoader.parse("x.json", fileWithStep(step.replace("100", "0"))))
                    .isInstanceOf(InvalidVectorException.class)
                    .hasMessageContaining("deadline_ms");
        });
    }

    private static String withRequirements(final String requirements) {
        return vector("a", requirements, SETUP, "[" + STEP + "]");
    }

    @Test
    void requirementsIsARequiredListOfRequirementIds() {
        final ConformanceVector vector = VectorLoader.parse(
                        "x.json", file(withRequirements("[\"req-a-b\",\"req-c-send\"]")))
                .get(0);
        assertSoftly(softly -> {
            softly.assertThat(vector.requirements()).containsExactly("req-a-b", "req-c-send");
            softly.assertThatThrownBy(() -> vector.requirements().add("x"))
                    .isInstanceOf(UnsupportedOperationException.class);
        });
    }

    @Test
    void optionalFieldsMayBeOmitted() {

        final String steps = "[" + STEP
                + ",{\"kind\":\"request\",\"type\":256,\"send\":[{\"type\":\"PREFACE\"},{\"type\":\"HELLO\"},"
                + "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"},"
                + "{\"type\":\"RESET\",\"stream_id\":\"1\",\"error_code\":\"CANCEL\"},"
                + "{\"type\":256,\"stream_id\":\"1\"}],\"events\":[]},"
                + "{\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":\"OK\",\"send\":[],\"events\":[]}]";

        assertThat(VectorLoader.parse("x.json", file(vector("a", "[\"req-a-b\"]", SETUP, steps))))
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

        assertThat(VectorLoader.parse("x.json", file(vector("a", "[\"req-a-b\",\"req-c-send\"]", setup, steps))))
                .hasSize(1);
    }

    @Test
    void streamNumbersAboveTwoToThe53AreReadExactly() {
        final String big = "9007199254740993";
        final String setup = "{\"role\":\"client\",\"established\":true,\"next_stream_id\":\"" + big + "\"}";
        final String steps = "[{\"kind\":\"respond\",\"stream_id\":\"" + big + "\",\"status\":\"OK\","
                + "\"send\":[{\"type\":\"RESET\",\"stream_id\":\"" + big + "\",\"error_code\":\"CANCEL\"}],"
                + "\"events\":[{\"event\":\"result\",\"stream_id\":\"" + big
                + "\",\"status\":\"OK\",\"certainty\":\"response\"}]}]";

        final ConformanceVector vector = VectorLoader.parse("x.json", file(vector("a", "[\"req-a-b\"]", setup, steps)))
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
        tests.add(rejected(
                "step stream_id",
                fileWithStep("\"kind\":\"cancel\",\"stream_id\":1,\"send\":[],\"events\":[]"),
                "stream_id",
                "문자열"));
        tests.add(rejected("app frame stream_id", recvWithSend("{\"type\":256,\"stream_id\":1}"), "stream_id", "문자열"));
        tests.add(rejected(
                "reset stream_id",
                recvWithSend("{\"type\":\"RESET\",\"stream_id\":1,\"error_code\":\"CANCEL\"}"),
                "stream_id",
                "문자열"));
        tests.add(rejected(
                "control frame stream_id", recvWithSend("{\"type\":\"HELLO\",\"stream_id\":0}"), "stream_id", "문자열"));
        tests.add(rejected(
                "event stream_id",
                recvWithEvent("{\"event\":\"result\",\"stream_id\":1,\"status\":\"OK\",\"certainty\":\"response\"}"),
                "stream_id",
                "문자열"));
        tests.add(rejected(
                "on RESET",
                recvWithSend(
                        "{\"type\":\"RESET\",\"stream_id\":\"1\",\"error_code\":\"CANCEL\",\"last_stream_id\":\"0\"}"),
                "알 수 없는 필드",
                "last_stream_id"));
        tests.add(rejected(
                "leading zero",
                fileWithStep("\"kind\":\"cancel\",\"stream_id\":\"01\",\"send\":[],\"events\":[]"),
                "stream_id"));
        tests.add(rejected(
                "signed",
                fileWithStep("\"kind\":\"cancel\",\"stream_id\":\"+1\",\"send\":[],\"events\":[]"),
                "stream_id"));
        return assertTests(tests);
    }

    private static DynamicTest rejected(final String name, final String json, final String... messageParts) {
        return DynamicTest.dynamicTest(
                name,
                () -> assertThatThrownBy(() -> VectorLoader.parse("x.json", json))
                        .isInstanceOf(InvalidVectorException.class)
                        .hasMessageContaining("x.json")
                        .hasMessageContainingAll(messageParts));
    }

    private static Stream<DynamicTest> assertTests(final List<DynamicTest> tests) {
        assertThat(tests).isNotEmpty();
        return tests.stream();
    }

    @TestFactory
    Stream<DynamicTest> rejectsTopLevelViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("higher format", "{\"format\":3,\"vectors\":[]}", "format"));
        tests.add(rejected("format 1", "{\"format\":1,\"vectors\":[]}", "format"));
        tests.add(rejected("zero format", "{\"format\":0,\"vectors\":[]}", "format"));
        tests.add(rejected("non-integer format", "{\"format\":\"2\",\"vectors\":[]}", "format"));
        tests.add(rejected("missing format", "{\"vectors\":[]}", "필수 필드 누락", "format"));
        tests.add(rejected("missing vectors", "{\"format\":2}", "필수 필드 누락", "vectors"));
        tests.add(rejected("unknown top-level field", "{\"format\":2,\"vectors\":[],\"x\":1}", "알 수 없는 필드", "x"));
        tests.add(rejected("legacy top-level array", "[]", "객체"));
        tests.add(rejected("empty file", "  \n", "비어"));
        tests.add(rejected("syntax error", "{\"format\":", "JSON"));
        tests.add(rejected("trailing content", "{\"format\":2,\"vectors\":[]} []", "JSON"));
        tests.add(rejected("duplicate json key", "{\"format\":2,\"format\":2,\"vectors\":[]}", "중복 키", "format"));
        tests.add(rejected("vector not an object", "{\"format\":2,\"vectors\":[\"a\"]}", "[0]", "객체"));
        return assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsVectorViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected(
                "unknown vector field",
                file(VALID_VECTOR.replace("\"id\":\"a\"", "\"id\":\"a\",\"result\":\"valid\"")),
                "알 수 없는 필드",
                "result",
                "a"));
        tests.add(rejected("missing id", file(VALID_VECTOR.replace("\"id\":\"a\",", "")), "필수 필드 누락", "id"));
        tests.add(rejected(
                "missing description",
                file(VALID_VECTOR.replace("\"description\":\"d\",", "")),
                "필수 필드 누락",
                "description",
                "a"));
        tests.add(rejected(
                "missing requirements",
                file(VALID_VECTOR.replace("\"requirements\":[\"req-a-b\"],", "")),
                "필수 필드 누락",
                "requirements",
                "a"));
        tests.add(rejected(
                "leftover spec field",
                file(VALID_VECTOR.replace("\"requirements\"", "\"spec\":[\"3.4\"],\"requirements\"")),
                "spec",
                "a"));
        tests.add(rejected(
                "missing setup", file(VALID_VECTOR.replace("\"setup\":" + SETUP + ",", "")), "필수 필드 누락", "setup", "a"));
        tests.add(rejected(
                "missing steps",
                file(vector("a", "[\"req-a-b\"]", SETUP, "[]").replace(",\"steps\":[]", "")),
                "필수 필드 누락",
                "steps",
                "a"));
        tests.add(rejected("duplicate id in file", file(VALID_VECTOR, VALID_VECTOR), "id 중복", "a"));
        for (final String badId : new String[] {"", "A", "a_b", "-a", "a-", "a--b", "a b", "가"}) {
            tests.add(rejected(
                    "bad id '" + badId + "'", file(vector(badId, "[\"req-a-b\"]", SETUP, "[" + STEP + "]")), "id"));
        }
        tests.add(rejected("non-string id", file(VALID_VECTOR.replace("\"id\":\"a\"", "\"id\":1")), "id", "문자열"));
        tests.add(rejected(
                "empty description",
                file(VALID_VECTOR.replace("\"description\":\"d\"", "\"description\":\"\"")),
                "description",
                "a"));
        tests.add(rejected("empty steps", file(vector("a", "[\"req-a-b\"]", SETUP, "[]")), "steps", "a"));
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
            tests.add(rejected("bad requirements " + bad, file(withRequirements(bad)), "requirements", "a"));
        }
        return assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsSetupViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("missing role", fileWithSetup("{\"established\":true}"), "role", "a"));
        tests.add(rejected("missing established", fileWithSetup("{\"role\":\"client\"}"), "established", "a"));
        tests.add(rejected(
                "unknown field", fileWithSetup("{\"role\":\"client\",\"established\":true,\"x\":1}"), "x", "a"));
        tests.add(rejected("bad role", fileWithSetup("{\"role\":\"peer\",\"established\":true}"), "role", "a"));
        tests.add(rejected(
                "unknown hello param",
                fileWithSetup("{\"role\":\"client\",\"established\":true,\"local_hello\":{\"x\":1}}"),
                "x",
                "a"));
        tests.add(rejected(
                "unknown config item",
                fileWithSetup("{\"role\":\"client\",\"established\":true,\"config\":{\"x\":1}}"),
                "x",
                "a"));
        tests.add(rejected(
                "config out of range",
                fileWithSetup("{\"role\":\"client\",\"established\":true,\"config\":{\"ack_timeout_ms\":0}}"),
                "ack_timeout_ms",
                "a"));
        return assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsStepViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected(
                "unknown step kind", fileWithStep("\"kind\":\"wait\",\"send\":[],\"events\":[]"), "kind", "wait", "a"));
        tests.add(rejected("missing step kind", fileWithStep("\"send\":[],\"events\":[]"), "kind", "a"));
        tests.add(
                rejected("missing send", fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"events\":[]"), "send", "a"));
        tests.add(rejected(
                "missing events", fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[]"), "events", "a"));
        tests.add(
                rejected("recv missing hex", fileWithStep("\"kind\":\"recv\",\"send\":[],\"events\":[]"), "hex", "a"));
        tests.add(rejected(
                "unknown step field",
                fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],\"events\":[],\"x\":1"),
                "x",
                "a"));
        tests.add(rejected(
                "field of another kind",
                fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"ms\":1,\"send\":[],\"events\":[]"),
                "ms",
                "a"));
        tests.add(rejected(
                "request type below 256",
                fileWithStep("\"kind\":\"request\",\"type\":255,\"send\":[],\"events\":[]"),
                "type",
                "a"));
        tests.add(rejected(
                "respond bad status",
                fileWithStep("\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":\"NOPE\",\"send\":[],\"events\":[]"),
                "status",
                "a"));
        tests.add(rejected(
                "respond reserved status below 17",
                fileWithStep("\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":16,\"send\":[],\"events\":[]"),
                "status",
                "a"));
        tests.add(rejected(
                "close bad error code",
                fileWithStep("\"kind\":\"close\",\"error_code\":\"NOPE\",\"send\":[],\"events\":[]"),
                "error_code",
                "a"));
        tests.add(rejected(
                "advance zero", fileWithStep("\"kind\":\"advance\",\"ms\":0,\"send\":[],\"events\":[]"), "ms", "a"));
        tests.add(rejected(
                "disconnect unknown field",
                fileWithStep("\"kind\":\"disconnect\",\"ms\":1,\"send\":[],\"events\":[]"),
                "알 수 없는 필드",
                "ms"));
        tests.add(rejected(
                "disconnect missing events",
                fileWithStep("\"kind\":\"disconnect\",\"send\":[]"),
                "필수 필드 누락",
                "events"));
        tests.add(rejected(
                "stream_id above 2^63-1",
                fileWithStep("\"kind\":\"cancel\",\"stream_id\":\"9223372036854775808\",\"send\":[],\"events\":[]"),
                "stream_id",
                "a"));
        tests.add(rejected(
                "send not an array",
                fileWithStep("\"kind\":\"recv\",\"hex\":\"00\",\"send\":{},\"events\":[]"),
                "send",
                "a"));
        return assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsBadHex() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected(
                "odd digits", fileWithStep("\"kind\":\"recv\",\"hex\":\"00f\",\"send\":[],\"events\":[]"), "홀수", "a"));
        tests.add(rejected(
                "non-hex char",
                fileWithStep("\"kind\":\"recv\",\"hex\":\"00zz\",\"send\":[],\"events\":[]"),
                "hex",
                "a"));
        tests.add(rejected(
                "uppercase", fileWithStep("\"kind\":\"recv\",\"hex\":\"00FF\",\"send\":[],\"events\":[]"), "대문자", "a"));
        tests.add(rejected(
                "odd digits in request payload",
                fileWithStep("\"kind\":\"request\",\"type\":256,\"payload\":\"0\",\"send\":[],\"events\":[]"),
                "홀수",
                "a"));
        tests.add(rejected(
                "uppercase in extension value",
                fileWithStep(
                        "\"kind\":\"request\",\"type\":256,\"extensions\":[{\"tag\":1,\"value\":\"0A\"}],\"send\":[],\"events\":[]"),
                "대문자",
                "a"));
        tests.add(rejected(
                "extension missing value",
                fileWithStep(
                        "\"kind\":\"request\",\"type\":256,\"extensions\":[{\"tag\":1}],\"send\":[],\"events\":[]"),
                "value",
                "a"));
        return assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsBadExpectations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("unknown frame type name", recvWithSend("{\"type\":\"PONG\"}"), "type", "a"));
        tests.add(rejected("app frame type below 256", recvWithSend("{\"type\":3,\"stream_id\":\"1\"}"), "type", "a"));
        tests.add(rejected("ping missing payload", recvWithSend("{\"type\":\"PING\"}"), "payload", "a"));
        tests.add(
                rejected("ping short payload", recvWithSend("{\"type\":\"PING\",\"payload\":\"01\"}"), "payload", "a"));
        tests.add(rejected(
                "reset missing stream_id",
                recvWithSend("{\"type\":\"RESET\",\"error_code\":\"NO_ERROR\"}"),
                "stream_id",
                "a"));
        tests.add(rejected("frame unknown field", recvWithSend("{\"type\":\"PREFACE\",\"x\":1}"), "x", "a"));
        tests.add(rejected("unknown event", recvWithEvent("{\"event\":\"opened\"}"), "event", "a"));
        tests.add(rejected(
                "result event missing status",
                recvWithEvent("{\"event\":\"result\",\"stream_id\":\"1\",\"certainty\":\"response\"}"),
                "status",
                "a"));
        tests.add(rejected("closed event unknown field", recvWithEvent("{\"event\":\"closed\",\"x\":1}"), "x", "a"));
        return assertTests(tests);
    }

    private static String invalidVectorMessage(final String json) {
        try {
            VectorLoader.parse("x.json", json);
            throw new AssertionError("expected an invalid vector");
        } catch (InvalidVectorException failure) {
            return Objects.requireNonNull(failure.getMessage());
        }
    }

    @Test
    void errorMessagesFollowFileLocationPathFormat() {
        assertSoftly(softly -> {
            softly.assertThat(invalidVectorMessage("{\"format\":1,\"vectors\":[]}"))
                    .isEqualTo("x.json: format: 지원하지 않는 format이다(아는 것은 2): 1");
            softly.assertThatThrownBy(() -> VectorLoader.parse("x.json", "{\"format\":2,\"vectors\":[]"))
                    .hasMessageStartingWith("x.json: JSON 문법 오류: ");
            softly.assertThat(invalidVectorMessage("  ")).isEqualTo("x.json: 파일이 비어 있다");
            softly.assertThat(invalidVectorMessage("[]")).isEqualTo("x.json: 객체여야 한다");
            softly.assertThat(invalidVectorMessage("{\"format\":2,\"vectors\":[1]}"))
                    .isEqualTo("x.json: [0] 객체여야 한다");
            softly.assertThat(invalidVectorMessage(
                            file(VALID_VECTOR.replace("\"description\":\"d\"", "\"description\":\"\""))))
                    .isEqualTo("x.json: [0](id=a) description: 비어 있으면 안 된다");
            softly.assertThat(invalidVectorMessage(file(VALID_VECTOR, VALID_VECTOR)))
                    .isEqualTo("x.json: [1](id=a) id 중복");
            softly.assertThat(invalidVectorMessage(recvWithSend("{\"type\":\"PING\",\"payload\":\"01\"}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].send[0].payload: 공백 없는 소문자 16자리 hex여야 한다: '01'");
            softly.assertThat(invalidVectorMessage(fileWithStep("\"kind\":\"wait\",\"send\":[],\"events\":[]")))
                    .isEqualTo("x.json: [0](id=a) steps[0].kind: 알 수 없는 단계 kind: wait");
            softly.assertThat(invalidVectorMessage(recvWithEvent("{\"event\":\"opened\"}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].events[0].event: 알 수 없는 event: opened");
            softly.assertThat(invalidVectorMessage(recvWithSend("{\"type\":\"PONG\"}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].send[0].type: 알 수 없는 프레임 type: PONG");
            softly.assertThat(invalidVectorMessage(recvWithSend("{}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].send[0]: 필수 필드 누락: type");
            softly.assertThat(invalidVectorMessage(recvWithEvent("{}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].events[0]: 필수 필드 누락: event");
            softly.assertThat(invalidVectorMessage(fileWithStep("\"send\":[],\"events\":[]")))
                    .isEqualTo("x.json: [0](id=a) steps[0]: 필수 필드 누락: kind");
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsControlFrameFieldViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected(
                "hello flag other than ACK", recvWithSend("{\"type\":\"HELLO\",\"flags\":[\"END\"]}"), "flags"));
        tests.add(rejected(
                "hello stream_id not zero", recvWithSend("{\"type\":\"HELLO\",\"stream_id\":\"1\"}"), "stream_id"));
        tests.add(rejected(
                "ping duplicate flag",
                recvWithSend("{\"type\":\"PING\",\"flags\":[\"ACK\",\"ACK\"],\"payload\":\"0102030405060708\"}"),
                "플래그 중복"));
        tests.add(rejected(
                "ping stream_id not zero",
                recvWithSend("{\"type\":\"PING\",\"stream_id\":\"2\",\"payload\":\"0102030405060708\"}"),
                "stream_id"));
        tests.add(rejected(
                "ping payload uppercase",
                recvWithSend("{\"type\":\"PING\",\"payload\":\"010203040506070A\"}"),
                "payload"));
        tests.add(rejected(
                "ping payload with spaces",
                recvWithSend("{\"type\":\"PING\",\"payload\":\"01020304 05060708\"}"),
                "payload"));
        tests.add(rejected(
                "close stream_id not zero",
                recvWithSend(
                        "{\"type\":\"CLOSE\",\"stream_id\":\"1\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}"),
                "stream_id"));
        tests.add(rejected(
                "reset stream_id zero",
                recvWithSend("{\"type\":\"RESET\",\"stream_id\":\"0\",\"error_code\":\"CANCEL\"}"),
                "stream_id"));
        tests.add(rejected("app frame missing stream_id", recvWithSend("{\"type\":256}"), "필수 필드 누락", "stream_id"));
        tests.add(
                rejected("hello params unknown field", recvWithSend("{\"type\":\"HELLO\",\"params\":{\"x\":1}}"), "x"));
        tests.add(rejected(
                "hello params out of u32",
                recvWithSend("{\"type\":\"HELLO\",\"params\":{\"max_frame_size\":4294967296}}"),
                "max_frame_size"));
        tests.add(rejected(
                "extension tag out of u16",
                fileWithStep(
                        "\"kind\":\"request\",\"type\":256,\"extensions\":[{\"tag\":65536,\"value\":\"\"}],\"send\":[],\"events\":[]"),
                "tag"));
        return assertTests(tests);
    }

    @Test
    void namedCodesAcceptOnlyTheReservedIntegerRange() {
        assertSoftly(softly -> {
            softly.assertThat(parseStatus(17)).hasSize(1);
            softly.assertThat(parseStatus(255)).hasSize(1);
            softly.assertThatThrownBy(() -> parseStatus(16)).isInstanceOf(InvalidVectorException.class);
            softly.assertThatThrownBy(() -> parseStatus(256)).isInstanceOf(InvalidVectorException.class);
            softly.assertThat(parseErrorCode("8")).hasSize(1);
            softly.assertThat(parseErrorCode("4294967295")).hasSize(1);
            softly.assertThatThrownBy(() -> parseErrorCode("7")).isInstanceOf(InvalidVectorException.class);
            softly.assertThatThrownBy(() -> parseErrorCode("4294967296")).isInstanceOf(InvalidVectorException.class);
        });
    }

    private static List<ConformanceVector> parseStatus(final int status) {
        return VectorLoader.parse(
                "x.json",
                fileWithStep("\"kind\":\"respond\",\"stream_id\":\"1\",\"status\":" + status
                        + ",\"send\":[],\"events\":[]"));
    }

    private static List<ConformanceVector> parseErrorCode(final String code) {
        return VectorLoader.parse(
                "x.json", fileWithStep("\"kind\":\"close\",\"error_code\":" + code + ",\"send\":[],\"events\":[]"));
    }

    private static String setupWith(final String extraFields) {
        return fileWithSetup("{\"role\":\"server\",\"established\":true," + extraFields + "}");
    }

    private static String clientSetupWith(final String extraFields) {
        return fileWithSetup("{\"role\":\"client\",\"established\":true," + extraFields + "}");
    }

    private static String fileWithTransportAndStep(final String transport, final String step) {
        return file(vector(
                "a",
                "[\"req-a-b\"]",
                "{\"role\":\"server\",\"established\":true,\"transport\":\"" + transport + "\"}",
                "[" + step + "]"));
    }

    @Test
    void closeRequiresLastStreamIdAsDecimalString() {
        assertSoftly(softly -> {
            softly.assertThat(
                            VectorLoader.parse(
                                    "x.json",
                                    recvWithSend(
                                            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"18446744073709551615\"}")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            recvWithSend("{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}")))
                    .hasSize(1);
        });
    }

    @Test
    void acceptsAnOptionalStringCloseReasonAndRejectsANonString() {
        assertSoftly(softly -> {
            softly.assertThatCode(
                            () -> VectorLoader.parse(
                                    "x.json",
                                    recvWithSend(
                                            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"\"}")))
                    .doesNotThrowAnyException();
            softly.assertThatThrownBy(
                            () -> VectorLoader.parse(
                                    "x.json",
                                    recvWithSend(
                                            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":1}")))
                    .hasMessageContaining("reason");
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsInvalidCloseLastStreamId() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected(
                "missing",
                recvWithSend("{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\"}"),
                "필수 필드 누락",
                "last_stream_id"));
        tests.add(rejected(
                "json number",
                recvWithSend("{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":1}"),
                "last_stream_id",
                "문자열"));
        tests.add(rejected(
                "above u64",
                recvWithSend(
                        "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"18446744073709551616\"}"),
                "last_stream_id"));
        tests.add(rejected(
                "leading zero",
                recvWithSend("{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"01\"}"),
                "last_stream_id"));
        return assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsFieldsRemovedInSpecification010() {
        final List<DynamicTest> tests = new ArrayList<>();
        for (final String hello : new String[] {"max_pending_bytes", "content_types", "content_type"}) {
            tests.add(rejected(
                    "local_hello." + hello, setupWith("\"local_hello\":{\"" + hello + "\":1}"), "알 수 없는 필드", hello));
        }
        tests.add(rejected(
                "config.draining_retention_limit",
                setupWith("\"config\":{\"draining_retention_limit\":1}"),
                "알 수 없는 필드",
                "draining_retention_limit"));
        tests.add(rejected(
                "config.hello_timeout_ms",
                setupWith("\"config\":{\"hello_timeout_ms\":1000}"),
                "알 수 없는 필드",
                "hello_timeout_ms"));
        for (final String flag : new String[] {"RESPONSE", "END"}) {
            tests.add(rejected(
                    "app frame flag " + flag,
                    recvWithSend("{\"type\":256,\"flags\":[\"" + flag + "\"],\"stream_id\":\"1\"}"),
                    "알 수 없는 필드",
                    "flags"));
        }
        for (final String name : new String[] {"FRAME_SIZE_ERROR", "HELLO_TIMEOUT", "STREAM_CLOSED"}) {
            tests.add(rejected(
                    "error_code " + name,
                    fileWithStep("\"kind\":\"close\",\"error_code\":\"" + name + "\",\"send\":[],\"events\":[]"),
                    "알 수 없는 이름",
                    name));
        }
        return assertTests(tests);
    }

    @Test
    void acceptsEveryErrorCodeNameOfSection252() {
        for (final String name : new String[] {
            "NO_ERROR",
            "PROTOCOL_ERROR",
            "INTERNAL_ERROR",
            "REFUSED",
            "CANCEL",
            "EXCESSIVE_USE",
            "UNRESPONSIVE",
            "UNAUTHENTICATED"
        }) {
            assertThat(VectorLoader.parse(
                            "x.json",
                            fileWithStep(
                                    "\"kind\":\"close\",\"error_code\":\"" + name + "\",\"send\":[],\"events\":[]")))
                    .hasSize(1);
        }
    }

    @TestFactory
    Stream<DynamicTest> rejectsPingStepViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected(
                "ping step missing payload",
                fileWithStep("\"kind\":\"ping\",\"send\":[],\"events\":[]"),
                "필수 필드 누락",
                "payload"));
        for (final String payload :
                new String[] {"0102", "010203040506070809", "010203040506070A", "01020304 05060708"}) {
            tests.add(rejected(
                    "ping step payload '" + payload + "'",
                    fileWithStep("\"kind\":\"ping\",\"payload\":\"" + payload + "\",\"send\":[],\"events\":[]"),
                    "payload"));
        }
        return assertTests(tests);
    }

    private static String fileWithEstablished(final boolean established, final String... steps) {
        return fileWithRole("server", established, steps);
    }

    private static String fileWithRole(final String role, final boolean established, final String... steps) {
        return file(vector(
                "a",
                "[\"req-a-b\"]",
                "{\"role\":\"" + role + "\",\"established\":" + established + "}",
                "[" + String.join(",", steps) + "]"));
    }

    @TestFactory
    Stream<DynamicTest> rejectsPingStepBeforeTheAuthGateOpens() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected(
                "ping as first step before establishment", fileWithEstablished(false, PING_STEP), "ping", "AUTH"));
        tests.add(rejected(
                "server ping after only the HELLO ACK",
                fileWithEstablished(false, HELLO_ACK_STEP, PING_STEP),
                "steps[1]",
                "AUTH"));
        tests.add(rejected(
                "server ping before the AUTH(ACK) step",
                fileWithEstablished(false, RECV_STEP, PING_STEP, AUTH_ACK_SEND),
                "steps[1]",
                "AUTH"));
        tests.add(rejected(
                "client ping before AUTH(ACK) arrives",
                fileWithRole("client", false, RECV_STEP, PING_STEP, AUTH_ACK_RECV),
                "steps[1]",
                "AUTH"));
        return assertTests(tests);
    }

    @Test
    void acceptsPingStepAfterTheAuthGateOpensOrWhenEstablished() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse("x.json", fileWithEstablished(false, AUTH_ACK_SEND, PING_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", fileWithRole("client", false, AUTH_ACK_RECV, PING_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", fileWithEstablished(true, PING_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", fileWithEstablished(false, RECV_STEP)))
                    .hasSize(1);
        });
    }

    private static String authFrame(final String fields) {
        return recvWithSend("{\"type\":\"AUTH\"" + (fields.isEmpty() ? "" : "," + fields) + "}");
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
                softly.assertThat(VectorLoader.parse("x.json", setupWith("\"auth\":" + auth)))
                        .hasSize(1);
            }
            softly.assertThat(VectorLoader.parse("x.json", setupWith("\"config\":{\"auth_timeout_ms\":1000}")))
                    .hasSize(1);
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsSetupAuthViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("auth not an object", setupWith("\"auth\":\"PLAIN\""), "auth", "객체"));
        tests.add(rejected("auth unknown field", setupWith("\"auth\":{\"user\":\"x\"}"), "auth", "알 수 없는 필드", "user"));
        tests.add(rejected("empty mechanism", setupWith("\"auth\":{\"mechanism\":\"\"}"), "auth.mechanism"));
        tests.add(rejected(
                "lowercase mechanism", setupWith("\"auth\":{\"mechanism\":\"plain\"}"), "auth.mechanism", "plain"));
        tests.add(rejected("space in mechanism", setupWith("\"auth\":{\"mechanism\":\"A B\"}"), "auth.mechanism"));
        tests.add(rejected(
                "21 character mechanism",
                setupWith("\"auth\":{\"mechanism\":\"ABCDEFGHIJKLMNOPQRSTU\"}"),
                "auth.mechanism",
                "20"));
        tests.add(rejected("numeric mechanism", setupWith("\"auth\":{\"mechanism\":1}"), "auth.mechanism"));
        tests.add(rejected(
                "odd credentials hex", setupWith("\"auth\":{\"credentials\":\"0\"}"), "auth.credentials", "홀수"));
        tests.add(rejected(
                "uppercase credentials hex",
                setupWith("\"auth\":{\"credentials\":\"0A\"}"),
                "auth.credentials",
                "대문자"));
        tests.add(rejected(
                "zero auth timeout", setupWith("\"config\":{\"auth_timeout_ms\":0}"), "config.auth_timeout_ms"));
        return assertTests(tests);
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
            assertThat(VectorLoader.parse("x.json", authFrame(frame))).as(frame).hasSize(1);
        }
    }

    @TestFactory
    Stream<DynamicTest> rejectsAuthItemViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("AUTH without mechanism", authFrame(""), "mechanism"));
        tests.add(rejected("AUTH with credentials only", authFrame("\"credentials\":\"00\""), "mechanism"));
        tests.add(rejected("AUTH with params", authFrame("\"mechanism\":\"PLAIN\",\"params\":{}"), "params", "ACK"));
        tests.add(rejected(
                "AUTH(ACK) with mechanism",
                authFrame("\"flags\":[\"ACK\"],\"mechanism\":\"PLAIN\""),
                "mechanism",
                "ACK"));
        tests.add(rejected(
                "AUTH(ACK) with credentials",
                authFrame("\"flags\":[\"ACK\"],\"credentials\":\"00\""),
                "credentials",
                "ACK"));
        tests.add(rejected("lowercase mechanism", authFrame("\"mechanism\":\"plain\""), "mechanism", "plain"));
        tests.add(rejected("nonzero stream_id", authFrame("\"mechanism\":\"PLAIN\",\"stream_id\":\"1\""), "stream_id"));
        tests.add(rejected(
                "unknown identifier name",
                authFrame("\"flags\":[\"ACK\"],\"params\":{\"lifetime\":1}"),
                "params",
                "알 수 없는 필드",
                "lifetime"));
        tests.add(rejected(
                "lifetime above u32",
                authFrame("\"flags\":[\"ACK\"],\"params\":{\"credential_lifetime\":4294967296}"),
                "credential_lifetime"));
        tests.add(rejected(
                "lifetime as string",
                authFrame("\"flags\":[\"ACK\"],\"params\":{\"credential_lifetime\":\"1\"}"),
                "credential_lifetime"));
        return assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsTransportViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("unknown transport", setupWith("\"transport\":\"udp\""), "transport"));
        tests.add(rejected(
                "recv step on websocket", fileWithTransportAndStep("websocket", RECV_STEP), "websocket", "recv"));
        tests.add(rejected(
                "recv_message step on explicit tcp",
                fileWithTransportAndStep("tcp", MESSAGE_STEP),
                "tcp",
                "recv_message"));
        tests.add(rejected(
                "recv_message step on default transport",
                file(vector("a", "[\"req-a-b\"]", SETUP, "[" + MESSAGE_STEP + "]")),
                "tcp",
                "recv_message"));
        tests.add(rejected(
                "recv_message bad opcode",
                fileWithTransportAndStep("websocket", MESSAGE_STEP.replace("\"binary\"", "\"ping\"")),
                "opcode"));
        tests.add(rejected(
                "recv_message missing opcode",
                fileWithTransportAndStep("websocket", MESSAGE_STEP.replace("\"opcode\":\"binary\",", "")),
                "필수 필드 누락",
                "opcode"));
        tests.add(rejected(
                "recv_message odd hex",
                fileWithTransportAndStep("websocket", MESSAGE_STEP.replace("\"00\"", "\"0\"")),
                "홀수"));
        return assertTests(tests);
    }

    private static String disconnectWithSend(final String send) {
        return "{\"kind\":\"disconnect\",\"send\":[" + send + "],\"events\":[]}";
    }

    @TestFactory
    Stream<DynamicTest> checksWebSocketCloseItems() {
        final String close = "{\"type\":\"WEBSOCKET_CLOSE\",\"code\":1000}";
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(DynamicTest.dynamicTest(
                "accepted on websocket",
                () -> assertThat(VectorLoader.parse(
                                "x.json", fileWithTransportAndStep("websocket", disconnectWithSend(close))))
                        .hasSize(1)));
        tests.add(rejected(
                "on tcp", fileWithTransportAndStep("tcp", disconnectWithSend(close)), "tcp", "WEBSOCKET_CLOSE"));
        tests.add(rejected(
                "code other than 1000",
                fileWithTransportAndStep("websocket", disconnectWithSend(close.replace("1000", "1001"))),
                "code"));
        tests.add(rejected(
                "missing code",
                fileWithTransportAndStep("websocket", disconnectWithSend("{\"type\":\"WEBSOCKET_CLOSE\"}")),
                "필수 필드 누락",
                "code"));
        return assertTests(tests);
    }

    @Test
    void acceptsWebsocketMessagesAndTcpBytes() {
        final String text = MESSAGE_STEP.replace("binary", "text");
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse("x.json", fileWithTransportAndStep("websocket", MESSAGE_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", fileWithTransportAndStep("websocket", text)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", fileWithTransportAndStep("tcp", RECV_STEP)))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            fileWithTransportAndStep(
                                    "websocket", "{\"kind\":\"disconnect\",\"send\":[],\"events\":[]}")))
                    .hasSize(1);
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsNextStreamIdViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("zero", clientSetupWith("\"next_stream_id\":\"0\""), "next_stream_id"));
        tests.add(rejected("2^63", setupWith("\"next_stream_id\":\"9223372036854775808\""), "next_stream_id"));
        tests.add(
                rejected("number instead of string", clientSetupWith("\"next_stream_id\":1"), "next_stream_id", "문자열"));
        tests.add(rejected("not decimal", clientSetupWith("\"next_stream_id\":\"0x1\""), "next_stream_id"));
        tests.add(rejected("leading zero", clientSetupWith("\"next_stream_id\":\"01\""), "next_stream_id"));
        tests.add(rejected(
                "above 2^63-1", clientSetupWith("\"next_stream_id\":\"9223372036854775809\""), "next_stream_id"));
        tests.add(rejected(
                "even for client", clientSetupWith("\"next_stream_id\":\"2\""), "next_stream_id", "client", "홀수"));
        tests.add(rejected("odd for server", setupWith("\"next_stream_id\":\"3\""), "next_stream_id", "server", "짝수"));
        return assertTests(tests);
    }

    @Test
    void acceptsNextStreamIdAtTheBoundaries() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse("x.json", clientSetupWith("\"next_stream_id\":\"1\"")))
                    .hasSize(1);
            softly.assertThat(
                            VectorLoader.parse("x.json", clientSetupWith("\"next_stream_id\":\"9223372036854775807\"")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", setupWith("\"next_stream_id\":\"2\"")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", setupWith("\"next_stream_id\":\"9223372036854775806\"")))
                    .hasSize(1);
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsKnownTypesViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(rejected("below 256", setupWith("\"known_types\":[256,255]"), "known_types"));
        tests.add(rejected("above u16", setupWith("\"known_types\":[65536]"), "known_types"));
        tests.add(rejected("non-integer element", setupWith("\"known_types\":[256.5]"), "known_types"));
        tests.add(rejected("string element", setupWith("\"known_types\":[\"256\"]"), "known_types"));
        tests.add(rejected("not an array", setupWith("\"known_types\":256"), "known_types", "배열"));
        tests.add(rejected("duplicate", setupWith("\"known_types\":[256,257,256]"), "known_types", "중복", "256"));
        return assertTests(tests);
    }

    @Test
    void acceptsKnownTypes() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoader.parse("x.json", setupWith("\"known_types\":[]")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse("x.json", setupWith("\"known_types\":[256,65535]")))
                    .hasSize(1);
        });
    }

    private static List<String> jsonBlocks(final String markdown) {
        final Matcher matcher =
                Pattern.compile("```json\\r?\\n(.*?)\\r?\\n```", Pattern.DOTALL).matcher(markdown);
        final List<String> blocks = new ArrayList<>();
        while (matcher.find()) {
            blocks.add(matcher.group(1));
        }
        return blocks;
    }

    @Test
    void jsonBlocksAreFoundWithLfAndCrlfLineEndings() {
        final String lineFeedDocument = "text\n```json\n{\"a\":1}\n```\nmore\n```json\n[2]\n```\n";

        assertSoftly(softly -> {
            softly.assertThat(jsonBlocks(lineFeedDocument)).containsExactly("{\"a\":1}", "[2]");
            softly.assertThat(jsonBlocks(lineFeedDocument.replace("\n", "\r\n")))
                    .containsExactly("{\"a\":1}", "[2]");
        });
    }

    private static String formatDocument() throws IOException {
        final Path doc = RequirementIndex.repositoryRoot().resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");
        return new String(Files.readAllBytes(doc), StandardCharsets.UTF_8);
    }

    @Test
    void jsonExamplesInTheFormatDocumentPassTheLoader() throws IOException {
        final List<String> blocks = jsonBlocks(formatDocument());
        assertSoftly(softly -> {
            for (int i = 0; i < blocks.size(); i++) {
                softly.assertThat(VectorLoader.parse("doc-example-" + (i + 1) + ".json", blocks.get(i)))
                        .isNotEmpty();
            }
            softly.assertThat(blocks).hasSizeGreaterThanOrEqualTo(4);
        });
    }

    @Test
    void firstFormatDocumentExampleMatchesTheSameVectorInSampleJson() throws IOException {
        final List<ConformanceVector> documented = VectorLoader.parse("doc-example-1.json", firstJsonBlockOfSection2());
        final Path sample = VectorSuite.defaultDirectory().resolve("sample.json");
        final List<ConformanceVector> shipped =
                VectorLoader.parse("sample.json", new String(Files.readAllBytes(sample), StandardCharsets.UTF_8));

        assertThat(comparableVectors(matchingVectors(documented, shipped)))
                .isNotEmpty()
                .containsExactlyElementsOf(comparableVectors(documented));
    }

    private static List<ConformanceVector> matchingVectors(
            final List<ConformanceVector> examples, final List<ConformanceVector> candidates) {
        return examples.stream()
                .map(example -> candidates.stream()
                        .filter(candidate -> candidate.id().equals(example.id()))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("sample.json의 같은 id 벡터가 없다: " + example.id())))
                .collect(Collectors.toList());
    }

    private static List<List<Object>> comparableVectors(final List<ConformanceVector> vectors) {
        return vectors.stream()
                .map(vector -> Arrays.<Object>asList(
                        vector.description(),
                        vector.requirements(),
                        withoutHexSpaces(vector.setup()),
                        vector.steps().stream()
                                .map(VectorLoaderTest::withoutHexSpaces)
                                .collect(Collectors.toList())))
                .collect(Collectors.toList());
    }

    private static String firstJsonBlockOfSection2() throws IOException {
        final String doc = formatDocument();
        final Matcher section = Pattern.compile("(?m)^## 2\\. [^\\n]*$(.*?)(?=^## |\\z)", Pattern.DOTALL)
                .matcher(doc);
        assertThat(section.find()).as("형식 문서 2절").isTrue();
        final List<String> blocks = jsonBlocks(section.group(1));
        assertThat(blocks).as("2절의 json 블록").isNotEmpty();
        return blocks.get(0);
    }

    private static JsonObject withoutHexSpaces(final JsonObject json) {
        final JsonObject copy = json.deepCopy();
        stripHexSpaces(copy);
        return copy;
    }

    private static void stripHexSpaces(final JsonElement node) {
        if (node.isJsonObject()) {
            for (final Map.Entry<String, JsonElement> field :
                    node.getAsJsonObject().entrySet()) {
                if (Objects.equals(field.getKey(), "hex") && field.getValue().isJsonPrimitive()) {
                    field.setValue(
                            new JsonPrimitive(field.getValue().getAsString().replaceAll("\\s+", "")));
                } else {
                    stripHexSpaces(field.getValue());
                }
            }
        } else if (node.isJsonArray()) {
            node.getAsJsonArray().forEach(VectorLoaderTest::stripHexSpaces);
        }
    }

    @Test
    void vectorKeepsItsOwnCopiesOfSetupAndSteps() {
        final ConformanceVector vector =
                VectorLoader.parse("x.json", file(VALID_VECTOR)).get(0);

        vector.setup().addProperty("role", "client");

        assertSoftly(softly -> {
            softly.assertThat(vector.setup().get("role").getAsString()).isEqualTo("server");
            softly.assertThatThrownBy(() -> vector.requirements().add("x"))
                    .isInstanceOf(UnsupportedOperationException.class);
            softly.assertThatThrownBy(() -> vector.steps().add(null)).isInstanceOf(UnsupportedOperationException.class);
        });
    }
}
