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
class ErrorMessagesFollowFileLocationPathFormatTest {

    @Test
    void errorMessagesFollowFileLocationPathFormat() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage("{\"format\":1,\"vectors\":[]}"))
                    .isEqualTo("x.json: format: 지원하지 않는 format이다(아는 것은 2): 1");
            softly.assertThatThrownBy(() -> VectorLoader.parse("x.json", "{\"format\":2,\"vectors\":[]"))
                    .hasMessageStartingWith("x.json: JSON 문법 오류: ");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage("  ")).isEqualTo("x.json: 파일이 비어 있다");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage("[]")).isEqualTo("x.json: 객체여야 한다");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage("{\"format\":2,\"vectors\":[1]}"))
                    .isEqualTo("x.json: [0] 객체여야 한다");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(VectorLoaderCases.file(
                            VectorLoaderTest.VALID_VECTOR.replace("\"description\":\"d\"", "\"description\":\"\""))))
                    .isEqualTo("x.json: [0](id=a) description: 비어 있으면 안 된다");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(
                            VectorLoaderCases.file(VectorLoaderTest.VALID_VECTOR, VectorLoaderTest.VALID_VECTOR)))
                    .isEqualTo("x.json: [1](id=a) id 중복");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(
                            VectorLoaderCases.recvWithSend("{\"type\":\"PING\",\"payload\":\"01\"}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].send[0].payload: 공백 없는 소문자 16자리 hex여야 한다: '01'");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(
                            VectorLoaderCases.fileWithStep("\"kind\":\"wait\",\"send\":[],\"events\":[]")))
                    .isEqualTo("x.json: [0](id=a) steps[0].kind: 알 수 없는 단계 kind: wait");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(
                            VectorLoaderCases.recvWithEvent("{\"event\":\"opened\"}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].events[0].event: 알 수 없는 event: opened");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(
                            VectorLoaderCases.recvWithSend("{\"type\":\"PONG\"}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].send[0].type: 알 수 없는 프레임 type: PONG");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(VectorLoaderCases.recvWithSend("{}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].send[0]: 필수 필드 누락: type");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(VectorLoaderCases.recvWithEvent("{}")))
                    .isEqualTo("x.json: [0](id=a) steps[0].events[0]: 필수 필드 누락: event");
            softly.assertThat(VectorLoaderSamples.invalidVectorMessage(
                            VectorLoaderCases.fileWithStep("\"send\":[],\"events\":[]")))
                    .isEqualTo("x.json: [0](id=a) steps[0]: 필수 필드 누락: kind");
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsControlFrameFieldViolations() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "hello flag other than ACK",
                VectorLoaderCases.recvWithSend("{\"type\":\"HELLO\",\"flags\":[\"END\"]}"),
                "flags"));
        tests.add(VectorLoaderCases.rejected(
                "hello stream_id not zero",
                VectorLoaderCases.recvWithSend("{\"type\":\"HELLO\",\"stream_id\":\"1\"}"),
                "stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "ping duplicate flag",
                VectorLoaderCases.recvWithSend(
                        "{\"type\":\"PING\",\"flags\":[\"ACK\",\"ACK\"],\"payload\":\"0102030405060708\"}"),
                "플래그 중복"));
        tests.add(VectorLoaderCases.rejected(
                "ping stream_id not zero",
                VectorLoaderCases.recvWithSend(
                        "{\"type\":\"PING\",\"stream_id\":\"2\",\"payload\":\"0102030405060708\"}"),
                "stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "ping payload uppercase",
                VectorLoaderCases.recvWithSend("{\"type\":\"PING\",\"payload\":\"010203040506070A\"}"),
                "payload"));
        tests.add(VectorLoaderCases.rejected(
                "ping payload with spaces",
                VectorLoaderCases.recvWithSend("{\"type\":\"PING\",\"payload\":\"01020304 05060708\"}"),
                "payload"));
        tests.add(VectorLoaderCases.rejected(
                "close stream_id not zero",
                VectorLoaderCases.recvWithSend(
                        "{\"type\":\"CLOSE\",\"stream_id\":\"1\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}"),
                "stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "reset stream_id zero",
                VectorLoaderCases.recvWithSend("{\"type\":\"RESET\",\"stream_id\":\"0\",\"error_code\":\"CANCEL\"}"),
                "stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "app frame missing stream_id",
                VectorLoaderCases.recvWithSend("{\"type\":256}"),
                "필수 필드 누락",
                "stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "hello params unknown field",
                VectorLoaderCases.recvWithSend("{\"type\":\"HELLO\",\"params\":{\"x\":1}}"),
                "x"));
        tests.add(VectorLoaderCases.rejected(
                "hello params out of u32",
                VectorLoaderCases.recvWithSend("{\"type\":\"HELLO\",\"params\":{\"max_frame_size\":4294967296}}"),
                "max_frame_size"));
        tests.add(VectorLoaderCases.rejected(
                "extension tag out of u16",
                VectorLoaderCases.fileWithStep(
                        "\"kind\":\"request\",\"type\":256,\"extensions\":[{\"tag\":65536,\"value\":\"\"}],\"send\":[],\"events\":[]"),
                "tag"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @Test
    void namedCodesAcceptOnlyTheReservedIntegerRange() {
        assertSoftly(softly -> {
            softly.assertThat(VectorLoaderSamples.parseStatus(17)).hasSize(1);
            softly.assertThat(VectorLoaderSamples.parseStatus(255)).hasSize(1);
            softly.assertThatThrownBy(() -> VectorLoaderSamples.parseStatus(16))
                    .isInstanceOf(InvalidVectorException.class);
            softly.assertThatThrownBy(() -> VectorLoaderSamples.parseStatus(256))
                    .isInstanceOf(InvalidVectorException.class);
            softly.assertThat(VectorLoaderSamples.parseErrorCode("8")).hasSize(1);
            softly.assertThat(VectorLoaderSamples.parseErrorCode("4294967295")).hasSize(1);
            softly.assertThatThrownBy(() -> VectorLoaderSamples.parseErrorCode("7"))
                    .isInstanceOf(InvalidVectorException.class);
            softly.assertThatThrownBy(() -> VectorLoaderSamples.parseErrorCode("4294967296"))
                    .isInstanceOf(InvalidVectorException.class);
        });
    }

    @Test
    void closeRequiresLastStreamIdAsDecimalString() {
        assertSoftly(softly -> {
            softly.assertThat(
                            VectorLoader.parse(
                                    "x.json",
                                    VectorLoaderCases.recvWithSend(
                                            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"18446744073709551615\"}")))
                    .hasSize(1);
            softly.assertThat(VectorLoader.parse(
                            "x.json",
                            VectorLoaderCases.recvWithSend(
                                    "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\"}")))
                    .hasSize(1);
        });
    }

    @Test
    void acceptsAnOptionalStringCloseReasonAndRejectsANonString() {
        assertSoftly(softly -> {
            softly.assertThatCode(
                            () -> VectorLoader.parse(
                                    "x.json",
                                    VectorLoaderCases.recvWithSend(
                                            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"\"}")))
                    .doesNotThrowAnyException();
            softly.assertThatThrownBy(
                            () -> VectorLoader.parse(
                                    "x.json",
                                    VectorLoaderCases.recvWithSend(
                                            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":1}")))
                    .hasMessageContaining("reason");
        });
    }

    @TestFactory
    Stream<DynamicTest> rejectsInvalidCloseLastStreamId() {
        final List<DynamicTest> tests = new ArrayList<>();
        tests.add(VectorLoaderCases.rejected(
                "missing",
                VectorLoaderCases.recvWithSend("{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\"}"),
                "필수 필드 누락",
                "last_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "json number",
                VectorLoaderCases.recvWithSend("{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":1}"),
                "last_stream_id",
                "문자열"));
        tests.add(VectorLoaderCases.rejected(
                "above u64",
                VectorLoaderCases.recvWithSend(
                        "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"18446744073709551616\"}"),
                "last_stream_id"));
        tests.add(VectorLoaderCases.rejected(
                "leading zero",
                VectorLoaderCases.recvWithSend(
                        "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"01\"}"),
                "last_stream_id"));
        return VectorLoaderSamples.assertTests(tests);
    }

    @TestFactory
    Stream<DynamicTest> rejectsFieldsRemovedInSpecification010() {
        final List<DynamicTest> tests = new ArrayList<>();
        for (final String hello : new String[] {"max_pending_bytes", "content_types", "content_type"}) {
            tests.add(VectorLoaderCases.rejected(
                    "local_hello." + hello,
                    VectorLoaderSamples.setupWith("\"local_hello\":{\"" + hello + "\":1}"),
                    "알 수 없는 필드",
                    hello));
        }
        tests.add(VectorLoaderCases.rejected(
                "config.draining_retention_limit",
                VectorLoaderSamples.setupWith("\"config\":{\"draining_retention_limit\":1}"),
                "알 수 없는 필드",
                "draining_retention_limit"));
        tests.add(VectorLoaderCases.rejected(
                "config.hello_timeout_ms",
                VectorLoaderSamples.setupWith("\"config\":{\"hello_timeout_ms\":1000}"),
                "알 수 없는 필드",
                "hello_timeout_ms"));
        for (final String flag : new String[] {"RESPONSE", "END"}) {
            tests.add(VectorLoaderCases.rejected(
                    "app frame flag " + flag,
                    VectorLoaderCases.recvWithSend("{\"type\":256,\"flags\":[\"" + flag + "\"],\"stream_id\":\"1\"}"),
                    "알 수 없는 필드",
                    "flags"));
        }
        for (final String name : new String[] {"FRAME_SIZE_ERROR", "HELLO_TIMEOUT", "STREAM_CLOSED"}) {
            tests.add(VectorLoaderCases.rejected(
                    "error_code " + name,
                    VectorLoaderCases.fileWithStep(
                            "\"kind\":\"close\",\"error_code\":\"" + name + "\",\"send\":[],\"events\":[]"),
                    "알 수 없는 이름",
                    name));
        }
        return VectorLoaderSamples.assertTests(tests);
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
                            VectorLoaderCases.fileWithStep(
                                    "\"kind\":\"close\",\"error_code\":\"" + name + "\",\"send\":[],\"events\":[]")))
                    .hasSize(1);
        }
    }
}
