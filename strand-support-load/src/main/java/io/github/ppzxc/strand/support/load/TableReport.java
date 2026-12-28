package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class TableReport {
    private static final String MEDIAN = "median";
    private static final String CLOSED_LOOP = "closedLoop";
    private static final String DIRECTION = "direction";
    private static final String LIMIT_SEARCH = "limitSearch";
    private static final double MEBIBYTE = 1 << 20;

    private TableReport() {}

    static String markdown(final JsonObject matrix) {
        final List<JsonObject> cells = matrix.getAsJsonArray("cells").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .toList();
        final boolean directions = cells.stream().anyMatch(cell -> cell.has(DIRECTION));
        final boolean limits = cells.stream().anyMatch(cell -> cell.has(LIMIT_SEARCH));
        final StringBuilder table = new StringBuilder(256);
        table.append(MarkdownRow.header(titles(directions, limits)));
        cells.forEach(cell -> table.append(MarkdownRow.row(values(cell, directions, limits))));
        if ((directions || limits) && cells.stream().anyMatch(TableReport::sharedHost)) {
            table.append(MarkdownRow.SHARED_HOST_NOTE);
        }
        return table.toString();
    }

    private static List<String> titles(final boolean directions, final boolean limits) {
        final List<String> titles = new ArrayList<>(List.of("transport", "tls", "conns", "body(B)"));
        if (directions) {
            titles.add(DIRECTION);
        }
        if (limits) {
            titles.add("inflight");
        }
        titles.add("throughput/s median [min–max]");
        if (directions) {
            titles.addAll(List.of("IN MiB/s", "OUT MiB/s"));
        }
        titles.addAll(List.of("@50% p50/p99/p99.9 µs", "@80% p50/p99/p99.9 µs", "errors", "unknown"));
        return titles;
    }

    private static List<String> values(final JsonObject cell, final boolean directions, final boolean limits) {
        final List<String> values = new ArrayList<>(List.of(
                cell.get("transport").getAsString(),
                cell.get("tls").getAsBoolean() ? "on" : "off(control)",
                cell.get("connections").getAsString(),
                cell.get("bodyBytes").getAsString()));
        if (directions) {
            values.add(cell.get(DIRECTION).getAsString());
        }
        values.addAll(cell.has(CLOSED_LOOP) ? measured(cell, directions, limits) : unmeasured(directions, limits));
        values.add(cell.get("errors").getAsString());
        values.add(cell.get("unknown").getAsString());
        return values;
    }

    private static List<String> measured(final JsonObject cell, final boolean directions, final boolean limits) {
        final JsonObject closed = cell.getAsJsonObject(CLOSED_LOOP);
        final JsonObject open = cell.getAsJsonObject("openLoop");
        final List<String> values = new ArrayList<>();
        if (limits) {
            values.add(cell.getAsJsonObject(LIMIT_SEARCH).get("inflight").getAsString());
        }
        values.add(throughput(closed));
        if (directions) {
            values.add(mebibytes(closed, "inBodyBytesPerSecond"));
            values.add(mebibytes(closed, "outBodyBytesPerSecond"));
        }
        values.add(latency(open.getAsJsonObject("50")));
        values.add(latency(open.getAsJsonObject("80")));
        return values;
    }

    private static List<String> unmeasured(final boolean directions, final boolean limits) {
        final List<String> values = new ArrayList<>();
        if (limits) {
            values.add(MarkdownRow.NONE);
        }
        values.add(Verdict.INCONCLUSIVE.label());
        values.addAll(Collections.nCopies(directions ? 4 : 2, MarkdownRow.NONE));
        return values;
    }

    private static boolean sharedHost(final JsonObject cell) {
        return MarkdownRow.searchedOnSharedHost(cell, LIMIT_SEARCH)
                || (cell.has(CLOSED_LOOP) && MarkdownRow.sharedHost(cell.getAsJsonObject(CLOSED_LOOP)));
    }

    private static String mark(final JsonObject scenario) {
        return MarkdownRow.loadgenBound(scenario) ? " (" + Verdict.INCONCLUSIVE.label() + ")" : "";
    }

    private static String mebibytes(final JsonObject scenario, final String name) {
        return String.format(
                Locale.ROOT,
                "%.1f",
                scenario.getAsJsonObject("summary")
                                .getAsJsonObject(name)
                                .get(MEDIAN)
                                .getAsDouble()
                        / MEBIBYTE);
    }

    private static String throughput(final JsonObject scenario) {
        final JsonObject stats = scenario.getAsJsonObject("summary").getAsJsonObject("throughputPerSecond");
        return String.format(
                        Locale.ROOT,
                        "%.0f [%.0f–%.0f]",
                        stats.get(MEDIAN).getAsDouble(),
                        stats.get("min").getAsDouble(),
                        stats.get("max").getAsDouble())
                + mark(scenario);
    }

    private static String latency(final JsonObject scenario) {
        final JsonObject latency = scenario.getAsJsonObject("summary").getAsJsonObject("latencyMicros");
        return String.format(
                        Locale.ROOT,
                        "%.0f / %.0f / %.0f",
                        latency.getAsJsonObject("p50").get(MEDIAN).getAsDouble(),
                        latency.getAsJsonObject("p99").get(MEDIAN).getAsDouble(),
                        latency.getAsJsonObject("p999").get(MEDIAN).getAsDouble())
                + mark(scenario);
    }
}
