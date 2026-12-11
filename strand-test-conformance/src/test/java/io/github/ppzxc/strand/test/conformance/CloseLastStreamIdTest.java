package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class CloseLastStreamIdTest {

    static final Path SPEC = RequirementIndex.specificationFile();
    static final Set<String> SHORT_CLOSES = new TreeSet<>(Arrays.asList(
            "close-races/close-payload-three-bytes-closes-silently",
            "close-races/close-payload-empty-closes-silently",
            "close-races/malformed-close-fails-pending-request-with-unavailable",
            "close-races/close-payload-eleven-bytes-closes-silently"));
    static final List<String> NEW_VECTORS = Arrays.asList(
            "close-races/close-last-stream-id-ends-crossed-request-as-not-processed",
            "close-races/error-close-last-stream-id-ends-crossed-request-as-not-processed",
            "close-races/close-last-stream-id-in-own-number-space-is-malformed",
            "close-races/close-last-stream-id-above-highest-sent-is-malformed",
            "close-races/close-payload-eleven-bytes-closes-silently",
            "close-races/first-close-last-stream-id-is-the-only-one-used",
            "backpressure/request-after-close-received-is-dropped-silently",
            "backpressure/request-after-close-sent-is-dropped-silently",
            "backpressure/request-after-close-with-regressed-number-closes-silently");

    static List<JsonObject> steps(final JsonObject vector) {
        final List<JsonObject> result = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray("steps")) {
            result.add(step.getAsJsonObject());
        }
        return result;
    }

    static List<String> receivedHex(final JsonObject step) {
        final String kind = step.get("kind").getAsString();
        List<String> receivedHex = new ArrayList<>();
        if (Objects.equals(kind, "recv") || Objects.equals(kind, "recv_message")) {
            receivedHex = Arrays.asList(step.get("hex").getAsString().replaceAll("\\s", ""));
        }
        return receivedHex;
    }

    static List<Long> closeFrames(final String hex) {
        final List<Long> result = new ArrayList<>();
        int pos = 0;
        while (hex.length() - pos >= 40) {
            final long length = Long.parseLong(hex.substring(pos, pos + 8), 16);
            final int type = Integer.parseInt(hex.substring(pos + 8, pos + 12), 16);
            final long total = (4 + length) * 2;
            if (length < 16 || hex.length() - pos < total) {
                break;
            }
            final long extensions = Long.parseLong(hex.substring(pos + 32, pos + 36), 16);
            if (type == Protocol.TYPE_CLOSE) {
                result.add(length - 16 - extensions);
            }
            pos += (int) total;
        }
        return result;
    }

    @Test
    void everyCloseTheImplementationSendsComparesLastStreamId() {
        assertSoftly(softly -> {
            int seen = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                for (final JsonObject step : steps(entry.getValue())) {
                    final List<JsonObject> closes = StreamSupport.stream(
                                    step.getAsJsonArray("send").spliterator(), false)
                            .map(JsonElement::getAsJsonObject)
                            .filter(frame -> Objects.equals(frame.get("type").getAsString(), "CLOSE"))
                            .collect(Collectors.toList());
                    for (final JsonObject frame : closes) {
                        seen++;
                        softly.assertThat(frame.has("last_stream_id"))
                                .as(entry.getKey())
                                .isTrue();
                        softly.assertThat(frame.get("last_stream_id").getAsString())
                                .as(entry.getKey())
                                .matches("0|[1-9][0-9]*");
                    }
                }
            }
            softly.assertThat(seen).isGreaterThan(40);
        });
    }

    @Test
    void everyCloseTheImplementationReceivesCarriesLastStreamIdBytes() {
        assertSoftly(softly -> {
            int seen = 0;
            for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
                seen += checkReceivedCloses(softly, entry.getKey(), entry.getValue());
            }
            softly.assertThat(seen).isGreaterThan(20);
        });
    }

    static int checkReceivedCloses(final SoftAssertions softly, final String key, final JsonObject vector) {
        int seen = 0;
        for (final JsonObject step : steps(vector)) {
            for (final String hex : receivedHex(step)) {
                for (final long close : closeFrames(hex)) {
                    seen++;
                    if (!SHORT_CLOSES.contains(key)) {
                        softly.assertThat(close).as(key).isGreaterThanOrEqualTo(12);
                    }
                }
            }
        }
        return seen;
    }

    @Test
    void shortCloseVectorsReallyReceiveAClosePayloadBelowTwelveBytes() {
        assertSoftly(softly -> {
            for (final String key : SHORT_CLOSES) {
                final JsonObject vector = RawVectors.byKey().get(key);
                softly.assertThat(vector).as(key).isNotNull();
                boolean found = false;
                for (final JsonObject step : steps(vector)) {
                    for (final String hex : receivedHex(step)) {
                        for (final long close : closeFrames(hex)) {
                            found = true;
                            softly.assertThat(close).as(key).isLessThan(12);
                        }
                    }
                }
                softly.assertThat(found).as(key).isTrue();
            }
        });
    }

    @Test
    void newVectorsExist() {
        for (final String key : NEW_VECTORS) {
            assertThat(RawVectors.byKey()).as(key).containsKey(key);
        }
    }

    static String results(final String key) {
        final StringBuilder summary = new StringBuilder();
        for (final JsonObject step : steps(RawVectors.byKey().get(key))) {
            for (final JsonElement e : step.getAsJsonArray("events")) {
                final JsonObject event = e.getAsJsonObject();
                if (Objects.equals(event.get("event").getAsString(), "result")) {
                    summary.append(event.get("stream_id").getAsString())
                            .append('=')
                            .append(event.get("certainty").getAsString())
                            .append(' ');
                }
            }
        }
        return summary.toString().trim();
    }

    static boolean collectRefusals(
            final JsonObject step, final String key, final boolean alreadyClosed, final List<String> refusals) {
        boolean closeSeen = alreadyClosed;
        for (final JsonElement item : step.getAsJsonArray("send")) {
            final JsonObject frame = item.getAsJsonObject();
            if (closeSeen
                    && Objects.equals(frame.get("type").getAsString(), "RESET")
                    && Objects.equals(frame.get("error_code").getAsString(), "REFUSED")) {
                refusals.add(key);
            }
            if (Objects.equals(frame.get("type").getAsString(), "CLOSE")) {
                closeSeen = true;
            }
        }
        return closeSeen;
    }
}
