package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This test reads specification text and checks it through AssertJ's fluent API; no product object boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class MaxFrameSizeRangeTest {

    private static final Path SPEC = RequirementIndex.specificationFile();
    private static final Path FORMAT =
            RequirementIndex.repositoryRoot().resolve("docs/specification/STRAND_CONFORMANCE_VECTORS.md");

    private static final long KIB_16 = 16L * 1024;
    private static final long MIB_1 = 1024L * 1024;

    private static final List<String> OLD_VALUES =
            Arrays.asList("4 MiB", "16 MiB", "4,194,304", "16,777,216", "16,777,217");

    private static String read(final Path file) throws IOException {
        return String.join("\n", Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    private static String helloValue(final String hex) {

        return hex.substring(hex.length() - 8);
    }

    private static long helloValueAt(final String key, final int step) {
        final JsonObject vector = RawVectors.byKey().get(key);
        assertThat(vector).as(key).isNotNull();
        final String hex = vector.getAsJsonArray("steps")
                .get(step)
                .getAsJsonObject()
                .get("hex")
                .getAsString();
        return Long.parseLong(helloValue(hex), 16);
    }

    @Test
    void specificationDefinesTheDefaultAndTheRangeInTheParameterTable() throws IOException {
        String row = null;
        for (final String line : Files.readAllLines(SPEC, StandardCharsets.UTF_8)) {
            if (line.startsWith("| `0x0001` | `max_frame_size`")) {
                row = line;
            }
        }
        assertThat(row).isNotNull().contains("65,536 (64 KiB)").contains("16 KiB\\~1 MiB");
    }

    @Test
    void noOldDefaultOrLimitRemainsInSpecificationOrFormatOrVectors() throws IOException {
        final List<String> texts = new ArrayList<>();
        texts.add(read(SPEC));
        texts.add(read(FORMAT));
        for (final Path file : RawVectors.files()) {
            texts.add(read(file));
        }
        for (final String text : texts) {
            assertThat(text).doesNotContain(OLD_VALUES);
        }
    }

    @Test
    void clientHelloBoundaryVectorsUseTheNewRange() {
        final String vectorPrefix = "hello-establishment/negotiation-";
        assertSoftly(softly -> {
            softly.assertThat(helloValueAt(vectorPrefix + "accepts-max-frame-size-at-range-minimum", 1))
                    .isEqualTo(KIB_16);
            softly.assertThat(helloValueAt(vectorPrefix + "accepts-max-frame-size-at-range-maximum", 1))
                    .isEqualTo(MIB_1);
            softly.assertThat(helloValueAt(vectorPrefix + "fails-when-client-max-frame-size-below-range", 1))
                    .isEqualTo(KIB_16 - 1);
            softly.assertThat(helloValueAt(vectorPrefix + "fails-when-client-max-frame-size-above-range", 1))
                    .isEqualTo(MIB_1 + 1);
        });
    }

    @Test
    void serverHelloBoundaryVectorsUseTheNewRange() {
        final String vectorPrefix = "hello-establishment/client-";
        assertSoftly(softly -> {
            softly.assertThat(helloValueAt(vectorPrefix + "accepts-server-max-frame-size-at-range-minimum", 0))
                    .isEqualTo(KIB_16);
            softly.assertThat(helloValueAt(vectorPrefix + "accepts-server-max-frame-size-at-range-maximum", 0))
                    .isEqualTo(MIB_1);
            softly.assertThat(helloValueAt(vectorPrefix + "rejects-server-max-frame-size-below-range", 0))
                    .isEqualTo(KIB_16 - 1);
            softly.assertThat(helloValueAt(vectorPrefix + "rejects-server-max-frame-size-above-range", 0))
                    .isEqualTo(MIB_1 + 1);
        });
    }
}
