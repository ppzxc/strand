package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

final class MatrixRunner {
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
        if (options.planOnly()) {
            result.addProperty("status", "PLAN");
            for (final Cell cell : cells) {
                cellArray.add(cellHeader(cell));
            }
        } else {
            final Path keystoreDir = Files.createTempDirectory("strand-load-matrix");
            try {
                final String keystore = cells.stream().anyMatch(Cell::tls)
                        ? LoadTls.createKeystore(keystoreDir).toString()
                        : null;
                for (final Cell cell : cells) {
                    cellArray.add(runCell(cell, keystore));
                }
            } finally {
                LoadTls.deleteTree(keystoreDir);
            }
            result.addProperty("status", "OK");
        }
        result.add("cells", cellArray);

        LoadOutput.emit(result, options.output(), options.out());
        if (options.output() != null && !options.planOnly()) {
            options.out().println(TableReport.markdown(result));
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
    private JsonObject runCell(final Cell cell, final @Nullable String keystore)
            throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final List<String> base = arguments(cell);
        final JsonObject json = cellHeader(cell);
        final JsonObject closed = options.findLimit()
                ? foundLimit(base, keystore, json)
                : new Orchestrator(RunConfig.parse(base), options.out(), keystore).execute();
        final List<JsonObject> scenarios = new ArrayList<>();
        if (closed != null) {
            final double saturation = closed.getAsJsonObject("summary")
                    .getAsJsonObject("throughputPerSecond")
                    .get("median")
                    .getAsDouble();
            final JsonObject open = new JsonObject();
            for (final String percent : new String[] {"50", "80"}) {
                final List<String> args = new ArrayList<>(base);
                args.addAll(List.of(
                        "--load-model", "open", "--rate", percent + "%", "--saturation", Double.toString(saturation)));
                open.add(percent, scenario(new Orchestrator(RunConfig.parse(args), options.out(), keystore).execute()));
            }
            json.add("closedLoop", scenario(closed));
            json.add("openLoop", open);
            scenarios.add(closed);
            open.entrySet().forEach(entry -> scenarios.add(entry.getValue().getAsJsonObject()));
        }
        addFailures(json, scenarios);
        return json;
    }

    private @Nullable JsonObject foundLimit(
            final List<String> arguments, final @Nullable String keystore, final JsonObject cell)
            throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final LimitSearch.Outcome outcome =
                new LimitSearch(RunConfig.parse(arguments), keystore == null ? "" : keystore, options.out()).search();
        cell.add("limitSearch", outcome.json());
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
