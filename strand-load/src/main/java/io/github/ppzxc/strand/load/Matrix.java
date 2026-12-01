package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class Matrix {
    private static final List<Integer> CORE_CONNECTIONS = List.of(1, 100);
    private static final List<Integer> CORE_BODIES = List.of(64, 1024);
    private static final List<Integer> WIDE_CONNECTIONS = List.of(1, 100, 1000);
    private static final List<Integer> EXTENDED_BODIES = List.of(64, 1024, 65_536);
    private static final List<String> TRANSPORTS = List.of("nio", "netty");
    private static final String WARMUP_OPTION = "--warmup";
    private static final String MEASURE_OPTION = "--measure";
    private static final String REPEAT_OPTION = "--repetitions";

    private final List<Integer> connections;
    private final List<Integer> bodies;
    private final List<String> transports;
    private final boolean extended;
    private final boolean planOnly;
    private final String warmup;
    private final String measure;
    private final String repetitions;
    private final @Nullable String output;
    private final PrintStream out;

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private Matrix(final Map<String, String> options, final PrintStream out) throws RunConfig.Invalid {
        this.extended = options.containsKey("--extended");
        this.planOnly = options.containsKey("--plan");
        this.connections = ints(options, "--connections-list", extended ? WIDE_CONNECTIONS : CORE_CONNECTIONS);
        this.bodies = ints(options, "--bodies-list", extended ? EXTENDED_BODIES : CORE_BODIES);
        final String transportList = options.get("--transports");
        this.transports = transportList == null ? TRANSPORTS : List.of(transportList.split(",", -1));
        for (final String transport : transports) {
            if (!RunConfig.TRANSPORTS.contains(transport)
                    && !Objects.equals(transport, "netty-tcp")
                    && !Objects.equals(transport, "netty-ws")) {
                throw new RunConfig.Invalid("--transports 값 '" + transport + "'을(를) 지원하지 않는다");
            }
        }
        this.warmup = options.getOrDefault(WARMUP_OPTION, "30s");
        this.measure = options.getOrDefault(MEASURE_OPTION, "60s");
        this.repetitions = options.getOrDefault(REPEAT_OPTION, "3");
        this.output = options.get("--output");
        this.out = out;

        RunConfig.parse(List.of(WARMUP_OPTION, warmup, MEASURE_OPTION, measure, REPEAT_OPTION, repetitions));
    }

    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UseConcurrentHashMap"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The options map is confined to this parse call and is never shared across threads.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Matrix parse(final List<String> args, final PrintStream out) throws RunConfig.Invalid {
        final Set<String> known = Set.of(
                "--connections-list",
                "--bodies-list",
                "--transports",
                "--extended",
                "--plan",
                WARMUP_OPTION,
                MEASURE_OPTION,
                REPEAT_OPTION,
                "--output");
        final Set<String> flags = Set.of("--extended", "--plan");
        final Map<String, String> options = new HashMap<>();
        for (final Iterator<String> optionIterator = args.iterator(); optionIterator.hasNext(); ) {
            final String name = optionIterator.next();
            if (!known.contains(name)) {
                throw new RunConfig.Invalid("모르는 옵션 " + name);
            }
            if (flags.contains(name)) {
                options.put(name, "true");
            } else if (optionIterator.hasNext()) {
                options.put(name, optionIterator.next());
            } else {
                throw new RunConfig.Invalid(name + " 값이 없다");
            }
        }
        return new Matrix(options, out);
    }

    private static List<Integer> ints(
            final Map<String, String> options, final String name, final List<Integer> fallback)
            throws RunConfig.Invalid {
        return parseInts(name, options.get(name), fallback);
    }

    private static List<Integer> parseInts(final String name, final @Nullable String raw, final List<Integer> fallback)
            throws RunConfig.Invalid {
        return raw == null ? fallback : parseIntList(name, raw);
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires the list accumulator at declaration before comma-separated values are validated.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static List<Integer> parseIntList(final String name, final String raw) throws RunConfig.Invalid {
        final List<Integer> values = new ArrayList<>();
        for (final String part : raw.split(",", -1)) {
            try {
                final int value = Integer.parseInt(part.trim());
                if (value <= 0) {
                    throw new RunConfig.Invalid(name + "의 값은 1 이상이어야 한다: " + raw);
                }
                values.add(value);
            } catch (NumberFormatException e) {
                throw new RunConfig.Invalid(name + "은(는) 쉼표로 구분한 정수여야 한다: " + raw, e);
            }
        }
        return List.copyOf(values);
    }

    void run() throws Orchestrator.RunFailed, IOException, InterruptedException, RunConfig.Invalid {
        new MatrixRunner(new MatrixRunner.RunOptions(
                        connections, bodies, transports, extended, planOnly, warmup, measure, repetitions, output, out))
                .run();
    }
}
