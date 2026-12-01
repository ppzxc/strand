package io.github.ppzxc.strand.load;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class MatrixRunner {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final RunOptions options;

    @SuppressWarnings("ImmutableMemberCollection")
    @PolicyException(
            rule = "ImmutableMemberCollection",
            reason =
                    "This internal record uses defensive JDK List.copyOf snapshots; adding Guava ImmutableList only for these carriers is not justified.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    record RunOptions(
            List<Integer> connections,
            List<Integer> bodies,
            List<String> transports,
            boolean extended,
            boolean planOnly,
            String warmup,
            String measure,
            String repetitions,
            @Nullable String output,
            PrintStream out) {
        RunOptions {
            connections = List.copyOf(connections);
            bodies = List.copyOf(bodies);
            transports = List.copyOf(transports);
        }
    }

    private enum Security {
        TLS,
        PLAINTEXT
    }

    MatrixRunner(final RunOptions options) {
        this.options = options;
    }

    private record Cell(String transport, Security security, int connections, int bodyBytes) {
        boolean tls() {
            return security == Security.TLS;
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Scenario cells are generated beside their selected matrix dimensions.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private List<Cell> cells() {
        final List<Cell> cells = new ArrayList<>();
        for (final int connections : options.connections()) {
            for (final int bodyBytes : options.bodies()) {
                for (final String transport : options.transports()) {
                    cells.add(new Cell(transport, Security.TLS, connections, bodyBytes));
                    if (options.extended()) {
                        cells.add(new Cell(transport, Security.PLAINTEXT, connections, bodyBytes));
                    }
                }
            }
        }
        return cells;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Matrix output is assembled from its validated options and completed cells.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void run() throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final List<Cell> cells = cells();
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

        final String json = GSON.toJson(result);
        if (options.output() == null) {
            options.out().println(json);
        } else {
            final Path path = Paths.get(options.output());
            final Path parent = path.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, json + System.lineSeparator());
            if (!options.planOnly()) {
                options.out().println(TableReport.markdown(result));
            }
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Each planned cell has one JSON header.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static JsonObject cellHeader(final Cell cell) {
        final JsonObject json = new JsonObject();
        json.addProperty("transport", cell.transport());
        json.addProperty("tls", cell.tls());
        json.addProperty("connections", cell.connections());
        json.addProperty("bodyBytes", cell.bodyBytes());
        return json;
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.AvoidInstantiatingObjectsInLoops"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "Each scenario keeps its argument list beside the scenario being measured.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason = "Each open-loop scenario needs independent arguments and result state.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private JsonObject runCell(final Cell cell, final @Nullable String keystore)
            throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        final List<String> base = new ArrayList<>(List.of(
                "--transport",
                cell.transport().startsWith("netty-") ? "netty" : cell.transport(),
                "--connections",
                String.valueOf(cell.connections()),
                "--body-bytes",
                String.valueOf(cell.bodyBytes()),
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
        final JsonObject closed = new Orchestrator(RunConfig.parse(base), options.out(), keystore).execute();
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

        final JsonObject json = cellHeader(cell);
        final JsonObject closedScenario = scenario(closed);
        json.add("closedLoop", closedScenario);
        json.add("openLoop", open);
        long errors = 0;
        long unknown = 0;
        final List<JsonObject> scenarios = new ArrayList<>(List.of(closedScenario));
        open.entrySet().forEach(entry -> scenarios.add(entry.getValue().getAsJsonObject()));
        for (final JsonObject scenario : scenarios) {
            for (final JsonElement run : scenario.getAsJsonArray("runs")) {
                final JsonObject measurement = run.getAsJsonObject().getAsJsonObject("measurement");
                errors += measurement.get("errors").getAsLong();
                unknown += measurement.get("unknown").getAsLong();
            }
        }
        json.addProperty("errors", errors);
        json.addProperty("unknown", unknown);
        return json;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason = "A scenario exposes config, runs, and summary from one completed result.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static JsonObject scenario(final JsonObject result) {
        final JsonObject json = new JsonObject();
        json.add("config", result.getAsJsonObject("metadata").getAsJsonObject("config"));
        json.add("runs", result.getAsJsonArray("runs"));
        json.add("summary", result.getAsJsonObject("summary"));
        return json;
    }
}
