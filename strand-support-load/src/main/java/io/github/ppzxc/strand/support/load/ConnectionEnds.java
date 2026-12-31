package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Result;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

final class ConnectionEnds {
    static final String COUNT = "connectionsEnded";
    static final String REASONS = "connectionEnds";

    private ConnectionEnds() {}

    static void addTo(final JsonObject report, final List<LoadClientSide.LoadConnection> connections) {
        final Map<String, Long> reasons = connections.stream()
                .map(LoadClientSide.LoadConnection::closed)
                .filter(Result::isDone)
                .map(Result::resultNow)
                .collect(Collectors.groupingBy(ConnectionEnds::reason, TreeMap::new, Collectors.counting()));
        report.addProperty(
                COUNT, reasons.values().stream().mapToLong(Long::longValue).sum());
        report.add(REASONS, json(reasons));
    }

    static JsonObject merge(final List<JsonObject> reports) {
        return json(reports.stream()
                .flatMap(report -> report.getAsJsonObject(REASONS).entrySet().stream())
                .collect(Collectors.groupingBy(
                        Map.Entry::getKey,
                        TreeMap::new,
                        Collectors.summingLong(entry -> entry.getValue().getAsLong()))));
    }

    private static String reason(final CloseNotice notice) {
        return notice.kind() + ":" + notice.errorCode() + ":"
                + notice.sender().map(Enum::name).orElse("none");
    }

    private static JsonObject json(final Map<String, Long> reasons) {
        final JsonObject json = new JsonObject();
        reasons.forEach(json::addProperty);
        return json;
    }
}
