package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.github.ppzxc.strand.core.internal.EndpointStreamSplitFixture.SplitCase;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.LawOfDemeter")
class EndpointStreamSplitTest {

    static final String GOLDEN_RESOURCE = "stream-split-golden.txt";
    static final int EXHAUSTIVE_LIMIT = 2000;

    private static List<Integer> oneByteEach(final int length) {
        final List<Integer> sizes = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            sizes.add(1);
        }
        return sizes;
    }

    private static List<Integer> randomSizes(final int length, final long seed, final int maxPiece) {
        final Random random = new Random(seed);
        final List<Integer> sizes = new ArrayList<>();
        int remaining = length;
        while (remaining > 0) {
            final int size = Math.min(remaining, 1 + random.nextInt(random.nextBoolean() ? 8 : maxPiece));
            sizes.add(size);
            remaining -= size;
        }
        return sizes;
    }

    private static List<Integer> splitPoints(final int length) {
        final List<Integer> points = new ArrayList<>();
        if (length <= EXHAUSTIVE_LIMIT) {
            for (int point = 1; point < length; point++) {
                points.add(point);
            }
        } else {
            final int[] around = {1, 3, 4, 5, 6, 7, 8, 9, 19, 20, 21, 24, 65_536, 131_072, 131_073};
            for (final int offset : new int[] {0, 40, 60}) {
                for (final int k : around) {
                    final int point = offset + k;
                    if (point > 0 && point < length) {
                        points.add(point);
                    }
                }
            }
            points.add(length / 2);
            points.add(length - 1);
        }
        return points;
    }

    private static void assertSplitInvariant(final SplitCase testCase) {
        final String whole = EndpointStreamSplitFixture.receivedWhole(testCase);
        final int length = testCase.stream.length;
        for (final int point : splitPoints(length)) {
            assertThat(EndpointStreamSplitFixture.receivedAs(testCase, Arrays.asList(point, length - point), false))
                    .as("둘로 나눈 지점 %d", point)
                    .isEqualTo(whole);
        }
        if (length <= EXHAUSTIVE_LIMIT) {
            assertThat(EndpointStreamSplitFixture.receivedAs(testCase, oneByteEach(length), false))
                    .as("1바이트씩")
                    .isEqualTo(whole);
        }
        final int maxPiece = length <= EXHAUSTIVE_LIMIT ? 700 : 5000;
        for (long seed = 1; seed <= 20; seed++) {
            final List<Integer> sizes = randomSizes(length, seed, maxPiece);
            assertThat(EndpointStreamSplitFixture.receivedAs(testCase, sizes, false))
                    .as("무작위 조각 시드 %d", seed)
                    .isEqualTo(whole);
            assertThat(EndpointStreamSplitFixture.receivedAs(testCase, sizes, true))
                    .as("조각마다 호출자 배열을 덮어써도, 시드 %d", seed)
                    .isEqualTo(whole);
        }
    }

    @Test
    void everyCaseGivesSameResultWhereverItIsSplit() {
        for (final Map.Entry<String, SplitCase> entry :
                EndpointStreamSplitFixture.cases().entrySet()) {
            assertThatCode(() -> assertSplitInvariant(entry.getValue()))
                    .as(entry.getKey())
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void casesReachTheirBranches() {
        final SoftAssertions softly = new SoftAssertions();
        final Map<String, SplitCase> cases = EndpointStreamSplitFixture.cases();
        softly.assertThat(EndpointStreamSplitFixture.receivedWhole(Objects.requireNonNull(cases.get("valid-server"))))
                .contains("event REQUEST_RECEIVED 1 ")
                .contains("event REQUEST_RECEIVED 5 ");
        for (final String closing : new String[] {
            "bad-length-then-request",
            "bad-length-close",
            "oversized-length-request",
            "oversized-length-close",
            "bad-preface",
            "first-frame-not-hello",
            "first-frame-tiny-length"
        }) {
            softly.assertThat(EndpointStreamSplitFixture.receivedWhole(Objects.requireNonNull(cases.get(closing))))
                    .as(closing)
                    .contains("event CLOSED");
        }
        softly.assertThat(EndpointStreamSplitFixture.receivedWhole(Objects.requireNonNull(cases.get("client-role"))))
                .contains("event REQUEST_RECEIVED 2 ");
        softly.assertThat(EndpointStreamSplitFixture.receivedWhole(
                        Objects.requireNonNull(cases.get("big-frame-then-small"))))
                .contains("event REQUEST_RECEIVED 1 ")
                .contains("event REQUEST_RECEIVED 3 ")
                .contains("event REQUEST_RECEIVED 5 ");
        softly.assertAll();
    }

    @Test
    void wholeStreamResultMatchesGoldenMaster() {
        final List<String> actual = new ArrayList<>();
        for (final Map.Entry<String, SplitCase> entry :
                EndpointStreamSplitFixture.cases().entrySet()) {
            actual.add(
                    entry.getKey() + " " + Golden.sha256(EndpointStreamSplitFixture.receivedWhole(entry.getValue())));
        }
        assertThat(actual).isEqualTo(Golden.lines(GOLDEN_RESOURCE, actual));
    }
}
