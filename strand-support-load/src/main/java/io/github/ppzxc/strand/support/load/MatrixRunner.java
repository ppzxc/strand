package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class MatrixRunner {
    private static final String LIMIT_SEARCH = "limitSearch";

    private final RunOptions options;

    @SuppressWarnings("ImmutableMemberCollection")
    record RunOptions(
            List<Integer> connections,
            List<Integer> bodies,
            List<Direction> directions,
            List<String> transports,
            boolean extended,
            boolean planOnly,
            boolean findLimit,
            List<String> shared,
            String warmup,
            String measure,
            String repetitions,
            @Nullable String output,
            PrintStream out) {
        RunOptions {
            connections = List.copyOf(connections);
            bodies = List.copyOf(bodies);
            directions = List.copyOf(directions);
            transports = List.copyOf(transports);
            shared = List.copyOf(shared);
        }
    }

    private enum Security {
        TLS,
        PLAINTEXT
    }

    MatrixRunner(final RunOptions options) {
        this.options = options;
    }

    private record Cell(String transport, Security security, int connections, int bodyBytes, Direction direction) {
        boolean tls() {
            return security == Security.TLS;
        }

        Bodies bodies() {
            return direction.bodies(bodyBytes);
        }
    }

    private List<Cell> cells() {
        final List<Direction> directions =
                options.directions().isEmpty() ? List.of(Direction.BOTH) : options.directions();
        final List<Cell> cells = new ArrayList<>();
        for (final int connections : options.connections()) {
            for (final int bodyBytes : options.bodies()) {
                for (final Direction direction : directions) {
                    addTransports(cells, connections, bodyBytes, direction);
                }
            }
        }
        return cells;
    }

    private void addTransports(
            final List<Cell> cells, final int connections, final int bodyBytes, final Direction direction) {
        for (final String transport : options.transports()) {
            cells.add(new Cell(transport, Security.TLS, connections, bodyBytes, direction));
            if (options.extended()) {
                cells.add(new Cell(transport, Security.PLAINTEXT, connections, bodyBytes, direction));
            }
        }
    }

    void run() throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final List<Cell> cells = cells();
        for (final Cell cell : cells) {
            RunConfig.parse(arguments(cell));
        }
        final JsonObject result = new JsonObject();
        result.addProperty("schemaVersion", 1);
        result.addProperty("kind", "matrix");
        final JsonObject metadata = LoadRunReport.environmentMetadata();
        metadata.addProperty("extended", options.extended());
        metadata.addProperty("warmup", options.warmup());
        metadata.addProperty("measure", options.measure());
        metadata.addProperty("repetitions", Integer.parseInt(options.repetitions()));
        result.add("metadata", metadata);

        final JsonArray cellArray = new JsonArray();
        result.add("cells", cellArray);
        if (options.planOnly()) {
            result.addProperty("status", "PLAN");
            for (final Cell cell : cells) {
                cellArray.add(cellHeader(cell));
            }
        } else {
            final LoadKeys keys = cells.stream().anyMatch(Cell::tls)
                    ? LoadKeys.create(RunConfig.parse(arguments(cells.get(0))).certificateName)
                    : null;
            measureCells(cells, keys, result, cellArray);
            result.addProperty("status", "OK");
        }

        LoadOutput.emit(result, options.output(), options.out());
        if (options.output() != null && !options.planOnly()) {
            options.out().println(TableReport.markdown(result));
        }
    }

    private void measureCells(
            final List<Cell> cells, final @Nullable LoadKeys keys, final JsonObject result, final JsonArray cellArray)
            throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        for (final Cell cell : cells) {
            final JsonObject json = cellHeader(cell);
            final int headerSize = json.size();
            cellArray.add(json);
            try {
                runCell(cell, keys, json);
            } catch (Orchestrator.RunFailed failure) {
                failure.measured().ifPresent(measured -> {
                    if (measured.has("steps")) {
                        json.add(LIMIT_SEARCH, measured);
                    } else {
                        json.add("interrupted", scenario(measured));
                    }
                });
                if (cellArray.size() > 1 || json.size() > headerSize) {
                    failure.keep(result);
                }
                throw failure;
            }
        }
    }

    private JsonObject cellHeader(final Cell cell) {
        final JsonObject json = new JsonObject();
        json.addProperty("transport", cell.transport());
        json.addProperty("tls", cell.tls());
        json.addProperty("connections", cell.connections());
        json.addProperty("bodyBytes", cell.bodyBytes());
        if (!options.directions().isEmpty()) {
            json.addProperty("direction", cell.direction().label());
            json.addProperty("requestBytes", cell.bodies().request());
            json.addProperty("responseBytes", cell.bodies().response());
        }
        return json;
    }

    private List<String> arguments(final Cell cell) {
        final List<String> base = new ArrayList<>(List.of(
                "--transport",
                cell.transport().startsWith("netty-") ? "netty" : cell.transport(),
                "--connections",
                String.valueOf(cell.connections()),
                "--request-bytes",
                String.valueOf(cell.bodies().request()),
                "--response-bytes",
                String.valueOf(cell.bodies().response()),
                "--warmup",
                options.warmup(),
                "--measure",
                options.measure(),
                "--repetitions",
                options.repetitions()));
        if (cell.transport().startsWith("netty-")) {
            base.addAll(List.of(
                    "--loadgen-transport",
                    "netty",
                    "--binding",
                    Objects.equals(cell.transport(), "netty-ws") ? "websocket" : "tcp"));
        }
        if (!cell.tls()) {
            base.add("--plaintext");
        }
        base.addAll(options.shared());
        return base;
    }

    @SuppressWarnings({"PMD.AvoidInstantiatingObjectsInLoops"})
    private void runCell(final Cell cell, final @Nullable LoadKeys keys, final JsonObject json)
            throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final List<String> base = arguments(cell);
        final JsonObject closed = options.findLimit()
                ? foundLimit(base, keys, json)
                : new Orchestrator(RunConfig.parse(base), options.out(), keys).execute();
        final List<JsonObject> scenarios = new ArrayList<>();
        if (closed != null) {
            final double saturation = closed.getAsJsonObject("summary")
                    .getAsJsonObject("throughputPerSecond")
                    .get("median")
                    .getAsDouble();
            final JsonObject open = new JsonObject();
            json.add("closedLoop", scenario(closed));
            json.add("openLoop", open);
            if (saturation <= 0) {
                throw new Orchestrator.RunFailed("폐쇄형 부하에서 성공한 요청이 없어 도착률을 정할 수 없다");
            }
            for (final String percent : new String[] {"50", "80"}) {
                final List<String> args = new ArrayList<>(base);
                args.addAll(List.of(
                        "--load-model", "open", "--rate", percent + "%", "--saturation", Double.toString(saturation)));
                open.add(percent, scenario(new Orchestrator(RunConfig.parse(args), options.out(), keys).execute()));
            }
            scenarios.add(closed);
            open.entrySet().forEach(entry -> scenarios.add(entry.getValue().getAsJsonObject()));
        }
        addFailures(json, scenarios);
    }

    private @Nullable JsonObject foundLimit(
            final List<String> arguments, final @Nullable LoadKeys keys, final JsonObject cell)
            throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final LimitSearch.Outcome outcome = new LimitSearch(RunConfig.parse(arguments), keys, options.out()).search();
        cell.add(LIMIT_SEARCH, outcome.json());
        return outcome instanceof LimitSearch.Found found ? found.confirmation() : null;
    }

    private static void addFailures(final JsonObject cell, final List<JsonObject> scenarios) {
        long errors = 0;
        long unknown = 0;
        for (final JsonObject scenario : scenarios) {
            for (final JsonElement run : scenario.getAsJsonArray("runs")) {
                final JsonObject measurement = run.getAsJsonObject().getAsJsonObject("measurement");
                errors += measurement.get("errors").getAsLong();
                unknown += measurement.get("unknown").getAsLong();
            }
        }
        cell.addProperty("errors", errors);
        cell.addProperty("unknown", unknown);
    }

    private static JsonObject scenario(final JsonObject result) {
        final JsonObject json = new JsonObject();
        json.add("config", result.getAsJsonObject("metadata").getAsJsonObject("config"));
        json.add("runs", result.getAsJsonArray("runs"));
        json.add("summary", result.getAsJsonObject("summary"));
        return json;
    }
}
