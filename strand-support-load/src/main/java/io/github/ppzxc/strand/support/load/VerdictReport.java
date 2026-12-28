package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;

final class VerdictReport {
    private static final double MEBIBYTE = 1 << 20;

    private VerdictReport() {}

    static String verdict(final JsonObject result) {
        final Verdict verdict = Verdict.valueOf(result.get(Judgement.OUTCOME).getAsString());
        final StringBuilder text =
                new StringBuilder(256).append("판정: ").append(verdict.label()).append('\n');
        for (final JsonElement reason : result.getAsJsonArray(Judgement.REASONS)) {
            text.append("- 판정 불가 이유: ").append(reason.getAsString()).append('\n');
        }
        for (final JsonElement violation : result.getAsJsonArray(Judgement.VIOLATIONS)) {
            text.append("- 위반: ")
                    .append(violation.getAsJsonObject().get("detail").getAsString())
                    .append('\n');
        }
        return text.toString();
    }

    static String overload(final JsonObject result) {
        final StringBuilder text = new StringBuilder(512);
        if (result.has("phases")) {
            text.append(MarkdownRow.header(List.of(
                    "구간",
                    "목표/s",
                    "성공/s",
                    "한계 대비",
                    "p99 µs",
                    "로컬 한도",
                    "그 밖의 처리 안 됨",
                    "결과 모름",
                    "그 밖의 오류",
                    "서버 RSS 최대 MiB",
                    "서버 RSS 끝 MiB")));
            for (final JsonElement phase : result.getAsJsonArray("phases")) {
                text.append(MarkdownRow.row(phase(phase.getAsJsonObject())));
            }
            text.append('\n').append(recovery(result.getAsJsonObject("recovery")));
        }
        text.append(verdict(result));
        if (MarkdownRow.sharedHost(result)
                || (result.has("limit")
                        && MarkdownRow.searchedOnSharedHost(result.getAsJsonObject("limit"), "search"))) {
            text.append(MarkdownRow.SHARED_HOST_NOTE);
        }
        return text.toString();
    }

    private static List<String> phase(final JsonObject phase) {
        final JsonObject failures = phase.getAsJsonObject("failures");
        return List.of(
                phase.get("name").getAsString(),
                String.format(
                        Locale.ROOT, "%.0f", phase.get("rateTargetPerSecond").getAsDouble()),
                String.format(
                        Locale.ROOT, "%.0f", phase.get("throughputPerSecond").getAsDouble()),
                String.format(
                        Locale.ROOT,
                        "%.0f%%",
                        100 * phase.get("throughputRatioToLimit").getAsDouble()),
                phase.getAsJsonObject("latencyMicros").get("p99").getAsString(),
                failures.get(FailureKind.LOCAL_LIMIT.label()).getAsString(),
                failures.get(FailureKind.NOT_PROCESSED.label()).getAsString(),
                failures.get(FailureKind.UNKNOWN.label()).getAsString(),
                failures.get(FailureKind.OTHER.label()).getAsString(),
                serverMebibytes(phase, "peakRssBytes"),
                serverMebibytes(phase, ResourceSampler.RSS_BYTES));
    }

    private static String serverMebibytes(final JsonObject phase, final String name) {
        return phase.get("server") instanceof JsonObject server
                ? String.format(Locale.ROOT, "%.0f", server.get(name).getAsLong() / MEBIBYTE)
                : MarkdownRow.NONE;
    }

    private static String recovery(final JsonObject recovery) {
        final String time = recovery.has("seconds") ? recovery.get("seconds").getAsString() + "초" : "회복하지 못함";
        return "회복 시간: " + time + " (기준 p99 "
                + recovery.get("baselineP99Micros").getAsString() + " µs, 회복으로 보는 p99 "
                + recovery.get("p99LimitMicros").getAsString() + " µs 이하)\n\n";
    }
}
