package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class CrossedRequestsAreNotProcessedAndTheOthersStayUnknownTest {

    @Test
    void crossedRequestsAreNotProcessedAndTheOthersStayUnknown() {
        assertSoftly(softly -> {
            softly.assertThat(CloseLastStreamIdTest.results(
                            "close-races/close-last-stream-id-ends-crossed-request-as-not-processed"))
                    .startsWith("3=not_processed");
            softly.assertThat(CloseLastStreamIdTest.results(
                            "close-races/error-close-last-stream-id-ends-crossed-request-as-not-processed"))
                    .isEqualTo("3=not_processed 1=unknown");
            softly.assertThat(CloseLastStreamIdTest.results(
                            "close-races/close-last-stream-id-above-highest-sent-is-malformed"))
                    .isEqualTo("1=unknown");
            softly.assertThat(CloseLastStreamIdTest.results(
                            "close-races/close-last-stream-id-in-own-number-space-is-malformed"))
                    .isEqualTo("1=unknown");
            softly.assertThat(CloseLastStreamIdTest.results(
                            "close-races/first-close-last-stream-id-is-the-only-one-used"))
                    .isEqualTo("5=not_processed");
        });
    }

    @Test
    void requestsAfterCloseAreDroppedWithoutAnyOutput() {
        assertSoftly(softly -> {
            for (final String key : Arrays.asList(
                    "backpressure/request-after-close-received-is-dropped-silently",
                    "backpressure/request-after-close-sent-is-dropped-silently")) {
                final JsonObject last = CloseLastStreamIdTest.steps(
                                RawVectors.byKey().get(key))
                        .get(CloseLastStreamIdTest.steps(RawVectors.byKey().get(key))
                                        .size()
                                - 1);
                softly.assertThat(last.get("kind").getAsString()).as(key).isEqualTo("recv");
                softly.assertThat(last.getAsJsonArray("send")).as(key).isEmpty();
                softly.assertThat(last.getAsJsonArray("events")).as(key).isEmpty();
            }
        });
    }

    @Test
    void oldRefusalAfterCloseRuleIsGoneFromSpecification() throws IOException {
        final String spec = new String(Files.readAllBytes(CloseLastStreamIdTest.SPEC), StandardCharsets.UTF_8);
        assertSoftly(softly -> {
            softly.assertThat(spec).doesNotContain("보내기로 한 `RESET(REFUSED)`");
            softly.assertThat(spec).doesNotContain("CLOSE를 보냈거나 받은 뒤이거나 `n + 1");
        });
    }

    @Test
    void noVectorRefusesARequestWithResetAfterAnyCloseWasSentOrReceived() {
        final List<String> refusals = new ArrayList<>();
        for (final Map.Entry<String, JsonObject> entry : RawVectors.byKey().entrySet()) {
            boolean closeSeen = false;
            for (final JsonObject step : CloseLastStreamIdTest.steps(entry.getValue())) {
                for (final String hex : CloseLastStreamIdTest.receivedHex(step)) {
                    if (!CloseLastStreamIdTest.closeFrames(hex).isEmpty()) {
                        closeSeen = true;
                    }
                }
                closeSeen = CloseLastStreamIdTest.collectRefusals(step, entry.getKey(), closeSeen, refusals);
            }
        }
        assertThat(refusals).isEmpty();
    }

    @Test
    void specificationHasTheClosePayloadAndTheGiveBackSubsection() throws IOException {
        final String spec = new String(Files.readAllBytes(CloseLastStreamIdTest.SPEC), StandardCharsets.UTF_8);
        assertThat(spec).contains("`last_stream_id` u64").contains("## 3.5").contains("#### 3.5.1");
    }
}
