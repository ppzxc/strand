package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
class FrameLayoutTest {

    private static final int HEADER_SIZE = 20;
    private static final int MIN_LENGTH = 16;

    private static final String PREFACE = "c0de535452";

    private static final Set<String> MALFORMED_KEYS = new TreeSet<>(Arrays.asList(
            "close-races/length-error-after-own-no-error-close-closes-without-resend",
            "close-races/close-length-below-minimum-closes-silently",
            "frame-checks/ping-length-fifteen-closes",
            "frame-checks/ping-length-zero-closes",
            "frame-checks/request-length-fifteen-closes",
            "frame-checks/request-length-zero-closes",
            "frame-checks/ping-length-above-max-frame-size-closes",
            "hello-establishment/server-first-frame-length-below-minimum-closes-silently",
            "hello-establishment/preface-http-request-closes-silently",
            "websocket/preface-seven-bytes-closes-silently",
            "websocket/preface-nine-bytes-closes-silently",
            "websocket/first-frame-shorter-than-header-closes-silently",
            "websocket/first-frame-size-mismatch-closes-with-protocol-error",
            "websocket/message-longer-than-frame-closes",
            "websocket/message-shorter-than-frame-closes",
            "websocket/close-message-size-mismatch-closes-silently"));

    private static List<String> hexes(final JsonObject vector) {
        final List<String> result = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray("steps")) {
            final JsonObject stepObject = step.getAsJsonObject();
            if (stepObject.has("hex")) {
                result.add(Bytes.compactHex(stepObject.get("hex").getAsString()));
            }
        }
        return result;
    }

    private static @Nullable String decodeProblem(final String hex) {
        final byte[] bytes = Bytes.fromHex(hex);
        int pos = hex.startsWith(PREFACE) ? 8 : 0;
        @Nullable String problem = null;
        while (pos < bytes.length && problem == null) {
            if (bytes.length - pos < HEADER_SIZE) {
                problem = "헤더(20바이트)보다 짧은 꼬리 " + (bytes.length - pos) + "바이트";
            } else {
                final long length = Bytes.readUnsignedInt(bytes, pos);
                if (length < MIN_LENGTH) {
                    problem = "length " + length + " < 16";
                } else if (pos + 4 + length > bytes.length) {
                    problem = "length " + length + "가 입력 끝을 넘음";
                } else {
                    pos += (int) (4 + length);
                }
            }
        }
        return problem;
    }

    @Test
    void everyFrameInEveryVectorDecodesWithA20ByteHeader() {
        for (final Path file : RawVectors.files()) {
            final String prefix = VectorSuite.fileKey(file) + "/";
            final List<JsonObject> valid = RawVectors.vectors(file).stream()
                    .filter(vector ->
                            !MALFORMED_KEYS.contains(prefix + vector.get("id").getAsString()))
                    .collect(Collectors.toList());
            for (final JsonObject vector : valid) {
                final String key = prefix + vector.get("id").getAsString();
                for (final String hex : hexes(vector)) {
                    assertThat(decodeProblem(hex)).as(key).isNull();
                }
            }
        }
    }

    @Test
    void intentionallyMalformedVectorsExist() {
        assertThat(RawVectors.byKey().keySet()).containsAll(MALFORMED_KEYS);
    }

    @Test
    void streamIdsAreWithin63Bits() {
        final Pattern field = Pattern.compile("\"(?:next_)?stream_id\":\"(\\d+)\"");
        final BigInteger max = BigInteger.ONE.shiftLeft(63).subtract(BigInteger.ONE);
        assertSoftly(softly -> {
            int found = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                final Matcher matcher = field.matcher(entry.getValue().toString());
                while (matcher.find()) {
                    found++;
                    softly.assertThat(unsigned(matcher.group(1)))
                            .as("%s의 %s", entry.getKey(), matcher.group())
                            .isLessThanOrEqualTo(max);
                }
            }
            softly.assertThat(found).isPositive();
        });
    }

    @Test
    void largestStreamIdIs2Pow63Minus1() {
        final JsonObject largest = RawVectors.byKey().get("streams/request-with-largest-stream-id-is-accepted");

        assertThat(hexes(largest).get(0).substring(16, 32)).isEqualTo("7fffffffffffffff");
    }

    private static BigInteger unsigned(final String digits) {
        return new BigInteger(digits);
    }
}
