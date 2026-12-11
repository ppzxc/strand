package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorRunnerCases {
    private VectorRunnerCases() {}

    static ConformanceVector vector(final String setup, final String... steps) {
        final JsonObject setupJson = JsonParser.parseString(setup).getAsJsonObject();
        final List<JsonObject> list = new ArrayList<>();
        for (final String step : steps) {
            list.add(JsonParser.parseString(step).getAsJsonObject());
        }
        return new ConformanceVector("v", "d", Arrays.asList("req-ping-ack-reply"), setupJson, list);
    }

    static String recv(final String hex, final String send, final String events) {
        return "{\"kind\":\"recv\",\"hex\":\"" + hex + "\",\"send\":" + send + ",\"events\":" + events + "}";
    }

    static String step(final String kind, final String fields, final String send, final String events) {
        return "{\"kind\":\"" + kind + "\"," + fields + "\"send\":" + send + ",\"events\":" + events + "}";
    }

    static String[] runnerSources() {
        return new String[] {"VectorRunner.java", "StepKind.java"};
    }

    static String sourceOf(final Path dir, final String file) throws IOException {
        return new String(Files.readAllBytes(dir.resolve(file)), StandardCharsets.UTF_8);
    }

    static void assertReportCounts(final ConformanceReport report) {
        assertSoftly(softly -> {
            softly.assertThat(report.count(VectorOutcome.Status.PASS)).isEqualTo(1);
            softly.assertThat(report.count(VectorOutcome.Status.FAIL)).isEqualTo(1);
            softly.assertThat(report.count(VectorOutcome.Status.UNSUPPORTED)).isEqualTo(1);
            softly.assertThat(report.passes()).isFalse();
            softly.assertThat(report.summary()).contains("failed FAIL", "skipped UNSUPPORTED");
        });
    }

    static void assertIntegratedPassingRules(final ConformanceReport passing, final ConformanceReport failing) {
        assertSoftly(softly -> {
            softly.assertThat(passing.count(VectorOutcome.Status.PASS)).isEqualTo(1);
            softly.assertThat(failing.count(VectorOutcome.Status.FAIL)).isEqualTo(1);
            softly.assertThat(failing.passes()).isFalse();
            softly.assertThat(failing.summary()).contains("integrated/v FAIL", "transport: wrong output");
        });
    }

    static void assertIntegratedFailuresAndCauses(final ConformanceReport integrated) {
        assertSoftly(softly -> softly.assertThat(integrated.summary())
                .contains("integrated/v FAIL", "core: wrong close; nio: missing reset")
                .doesNotContain("[[", "]; ["));
    }
}
