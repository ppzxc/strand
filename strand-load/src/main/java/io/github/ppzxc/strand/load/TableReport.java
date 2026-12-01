package io.github.ppzxc.strand.load;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TableReport {
    private static final String MEDIAN = "median";

    private TableReport() {}

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static String markdown(final JsonObject matrix) {
        final StringBuilder table = new StringBuilder(256);
        table.append(
                "| transport | tls | conns | body(B) | throughput/s median [min–max] | @50% p50/p99/p99.9 µs | @80% p50/p99/p99.9 µs | errors | unknown |\n|---|---|---|---|---|---|---|---|---|\n");
        for (final JsonElement element : matrix.getAsJsonArray("cells")) {
            final JsonObject cell = element.getAsJsonObject();
            final JsonObject closed = cell.getAsJsonObject("closedLoop");
            final JsonObject open = cell.getAsJsonObject("openLoop");
            table.append(String.format(
                    Locale.ROOT,
                    "| %s | %s | %d | %d | %s | %s | %s | %d | %d |%n",
                    cell.get("transport").getAsString(),
                    cell.get("tls").getAsBoolean() ? "on" : "off(control)",
                    cell.get("connections").getAsInt(),
                    cell.get("bodyBytes").getAsInt(),
                    throughput(closed),
                    latency(open.getAsJsonObject("50")),
                    latency(open.getAsJsonObject("80")),
                    cell.get("errors").getAsLong(),
                    cell.get("unknown").getAsLong()));
        }
        return table.toString();
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String throughput(final JsonObject scenario) {
        final JsonObject stats = scenario.getAsJsonObject("summary").getAsJsonObject("throughputPerSecond");
        return String.format(
                Locale.ROOT,
                "%.0f [%.0f–%.0f]",
                stats.get(MEDIAN).getAsDouble(),
                stats.get("min").getAsDouble(),
                stats.get("max").getAsDouble());
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static String latency(final JsonObject scenario) {
        final JsonObject latency = scenario.getAsJsonObject("summary").getAsJsonObject("latencyMicros");
        return String.format(
                Locale.ROOT,
                "%.0f / %.0f / %.0f",
                latency.getAsJsonObject("p50").get(MEDIAN).getAsDouble(),
                latency.getAsJsonObject("p99").get(MEDIAN).getAsDouble(),
                latency.getAsJsonObject("p999").get(MEDIAN).getAsDouble());
    }
}
