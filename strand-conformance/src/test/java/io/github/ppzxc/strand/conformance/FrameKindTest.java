package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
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
class FrameKindTest {

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The test sample map is populated once during class initialization and read afterward.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static final Map<String, String[]> SAMPLES = new LinkedHashMap<>();

    static {
        SAMPLES.put("PREFACE", new String[] {"{\"type\":\"PREFACE\"}"});
        SAMPLES.put("HELLO", new String[] {
            "{\"type\":\"HELLO\"}",
            "{\"type\":\"HELLO\",\"params\":{\"max_frame_size\":1024,\"capabilities\":3}}",
            "{\"type\":\"HELLO\",\"flags\":[\"ACK\"]}"
        });
        SAMPLES.put("PING", new String[] {
            "{\"type\":\"PING\",\"payload\":\"0102030405060708\"}",
            "{\"type\":\"PING\",\"flags\":[\"ACK\"],\"payload\":\"0102030405060708\"}"
        });
        SAMPLES.put("AUTH", new String[] {
            "{\"type\":\"AUTH\",\"mechanism\":\"ANONYMOUS\"}",
            "{\"type\":\"AUTH\",\"mechanism\":\"TOKEN\",\"credentials\":\"0a0b\"}",
            "{\"type\":\"AUTH\",\"flags\":[\"ACK\"]}",
            "{\"type\":\"AUTH\",\"flags\":[\"ACK\"],\"params\":{\"credential_lifetime\":3600}}"
        });
        SAMPLES.put("CLOSE", new String[] {
            "{\"type\":\"CLOSE\",\"error_code\":\"PROTOCOL_ERROR\",\"last_stream_id\":\"7\"}",
            "{\"type\":\"CLOSE\",\"error_code\":300,\"last_stream_id\":\"18446744073709551615\"}",
            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"\"}",
            "{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"0\",\"reason\":\"종료\"}"
        });
        SAMPLES.put("RESET", new String[] {"{\"type\":\"RESET\",\"stream_id\":\"3\",\"error_code\":\"CANCEL\"}"});
        SAMPLES.put("WEBSOCKET_CLOSE", new String[] {"{\"type\":\"WEBSOCKET_CLOSE\",\"code\":1000}"});
    }

    private static JsonObject json(final String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void everyNamedFrameKindHasASample() {
        assertThat(SAMPLES.keySet())
                .containsExactlyInAnyOrderElementsOf(FrameKind.shapesByName().keySet());
    }

    @Test
    void renderingTheExpectedJsonEqualsRenderingItsEncodedBytes() {
        for (final Map.Entry<String, String[]> kind : SAMPLES.entrySet()) {
            if (Objects.equals(kind.getKey(), "WEBSOCKET_CLOSE")) {
                continue;
            }
            for (final String sample : kind.getValue()) {
                final JsonObject frame = json(sample);
                final JsonArray expectedSend = new JsonArray();
                expectedSend.add(frame);
                assertThat(FrameKind.comparable(
                                FrameKind.describe(
                                        FrameKind.encode(frame), Objects.equals(kind.getKey(), "PREFACE"), true),
                                expectedSend))
                        .as(sample)
                        .containsExactly(FrameKind.expected(frame));
            }
        }
    }

    @Test
    void anApplicationFrameRendersTheSameFromJsonAndBytes() {

        final String request = "{\"type\":256,\"stream_id\":\"1\",\"payload\":\"abcd\"}";
        final String response = "{\"type\":300,\"stream_id\":\"2\",\"status\":\"NOT_FOUND\",\"payload\":\"\"}";
        final String reserved = "{\"type\":256,\"stream_id\":\"4\",\"status\":99}";
        for (final String sample : new String[] {request, response, reserved}) {
            final JsonObject frame = json(sample);
            assertThat(FrameKind.describe(FrameKind.encode(frame), false, true))
                    .as(sample)
                    .containsExactly(FrameKind.expected(frame));
        }
    }

    @Test
    void theServerRoleSkipsStatusOnEvenStreamsAndShowsItOnOddOnes() {
        final JsonObject own = json("{\"type\":256,\"stream_id\":\"2\",\"payload\":\"\"}");
        final JsonObject peers = json("{\"type\":256,\"stream_id\":\"1\",\"status\":\"OK\",\"payload\":\"\"}");

        assertSoftly(softly -> {
            softly.assertThat(FrameKind.describe(FrameKind.encode(own), false, false))
                    .containsExactly(FrameKind.expected(own));
            softly.assertThat(FrameKind.describe(FrameKind.encode(peers), false, false))
                    .containsExactly(FrameKind.expected(peers));
        });
    }

    @Test
    void renderingKeepsTheDocumentedFormatForFixedFrames() {
        final byte[] withExtensions =
                Bytes.fromHex("00000012" + "0002" + "02" + "00" + "0000000000000000" + "0002" + "0000" + "abcd");
        assertSoftly(softly -> {
            softly.assertThat(FrameKind.expected(
                            json("{\"type\":\"AUTH\",\"flags\":[\"ACK\"],\"params\":{\"credential_lifetime\":9}}")))
                    .isEqualTo("AUTH flags=ACK stream_id=0 params=credential_lifetime=9");
            softly.assertThat(FrameKind.expected(
                            json("{\"type\":\"CLOSE\",\"error_code\":\"NO_ERROR\",\"last_stream_id\":\"5\"}")))
                    .isEqualTo("CLOSE flags=- stream_id=0 error_code=NO_ERROR last_stream_id=5");
            softly.assertThat(FrameKind.describe(withExtensions, false, true))
                    .containsExactly("PING flags=0x02 stream_id=0 extensions=2 payload=");
        });
    }

    @Test
    void aWebSocketCloseHasNoBytesAndRendersFromItsCode() {
        final JsonObject close = json(SAMPLES.get("WEBSOCKET_CLOSE")[0]);

        assertSoftly(softly -> {
            softly.assertThat(FrameKind.webSocketClose(1000)).isEqualTo(FrameKind.expected(close));
            softly.assertThatThrownBy(() -> FrameKind.encode(close)).isInstanceOf(IllegalArgumentException.class);
        });
    }

    @Test
    void aFrameOfNoKnownKindRendersItsRawTypeNumber() {
        final byte[] bytes = Bytes.fromHex("00000010" + "0010" + "00" + "00" + "0000000000000000" + "00000000");

        assertThat(FrameKind.describe(bytes, false, true)).containsExactly("type=0x0010 flags=- stream_id=0 payload=");
    }

    @Test
    void malformedSentBytesFailAsReadableAssertions() {

        final byte[] tooShort = Bytes.fromHex("00000004" + "00000000");

        final byte[] tooLong = Bytes.fromHex("80000000" + "0010" + "00" + "00" + "0000000000000000" + "00000000");

        final byte[] badExtensions =
                Bytes.fromHex("00000010" + "0010" + "00" + "00" + "0000000000000000" + "00ff" + "0000");

        assertSoftly(softly -> {
            softly.assertThatThrownBy(() -> FrameKind.describe(tooShort, false, true))
                    .isInstanceOf(AssertionError.class);
            softly.assertThatThrownBy(() -> FrameKind.describe(tooLong, false, true))
                    .isInstanceOf(AssertionError.class);
            softly.assertThatThrownBy(() -> FrameKind.describe(badExtensions, false, true))
                    .isInstanceOf(AssertionError.class);
        });
    }
}
