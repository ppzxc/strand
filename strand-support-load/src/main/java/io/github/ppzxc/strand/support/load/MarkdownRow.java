package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

final class MarkdownRow {
    static final String NONE = "-";
    static final String SHARED_HOST_NOTE = "\n서버와 부하 생성기가 같은 머신에 있었다. 이 수치는 참고용이다.\n";
    static final String SHARED_HOST = "sharedHost";
    private static final String RUNS = "runs";
    private static final String MEASUREMENT = "measurement";

    private MarkdownRow() {}

    static String header(final List<String> titles) {
        return row(titles) + "|" + String.join("|", Collections.nCopies(titles.size(), "---")) + "|\n";
    }

    static String row(final List<String> values) {
        return "| " + String.join(" | ", values) + " |\n";
    }

    static boolean sharedHost(final JsonObject result) {
        return anyRun(result, run -> isTrue(run, SHARED_HOST));
    }

    static boolean searchedOnSharedHost(final JsonObject parent, final String search) {
        return parent.has(search) && isTrue(parent.getAsJsonObject(search), SHARED_HOST);
    }

    static boolean loadgenBound(final JsonObject result) {
        return anyRun(
                result,
                run -> isTrue(run.getAsJsonObject(MEASUREMENT), "loadgenBottleneck")
                        || isTrue(run.getAsJsonObject(MEASUREMENT), "loadgenCpuSaturated"));
    }

    private static boolean anyRun(final JsonObject result, final Predicate<JsonObject> condition) {
        return result.has(RUNS)
                && result.getAsJsonArray(RUNS).asList().stream()
                        .map(JsonElement::getAsJsonObject)
                        .anyMatch(condition);
    }

    private static boolean isTrue(final JsonObject json, final String name) {
        return json.has(name) && json.get(name).getAsBoolean();
    }
}
