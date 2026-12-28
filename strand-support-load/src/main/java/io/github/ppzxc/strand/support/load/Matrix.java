package io.github.ppzxc.strand.support.load;

import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

final class Matrix {
    private static final List<Integer> CORE_CONNECTIONS = List.of(1, 100);
    private static final List<Integer> CORE_BODIES = List.of(64, 1024);
    private static final List<Integer> WIDE_CONNECTIONS = List.of(1, 100, 1000);
    private static final List<Integer> EXTENDED_BODIES = List.of(64, 1024, 65_536);
    private static final List<String> TRANSPORTS = List.of("nio", "netty");
    private static final String WARMUP_OPTION = "--warmup";
    private static final String MEASURE_OPTION = "--measure";
    private static final String REPEAT_OPTION = "--repetitions";
    private static final String FIND_LIMIT = "--find-limit";

    private final List<Integer> connections;
    private final List<Integer> bodies;
    private final List<Direction> directions;
    private final List<String> transports;
    private final boolean extended;
    private final boolean planOnly;
    private final boolean findLimit;
    private final List<String> shared;
    private final String warmup;
    private final String measure;
    private final String repetitions;
    private final @Nullable String output;
    private final PrintStream out;

    private Matrix(final Map<String, String> options, final PrintStream out) throws RunConfig.Invalid {
        this.extended = options.containsKey("--extended");
        this.planOnly = options.containsKey("--plan");
        this.findLimit = options.containsKey(FIND_LIMIT);
        this.shared = options.entrySet().stream()
                .filter(option -> RunConfig.MATRIX_OPTIONS.contains(option.getKey()))
                .flatMap(option -> Stream.of(option.getKey(), option.getValue()))
                .toList();
        this.connections = ints(options, "--connections-list", extended ? WIDE_CONNECTIONS : CORE_CONNECTIONS);
        this.bodies = ints(options, "--bodies-list", extended ? EXTENDED_BODIES : CORE_BODIES);
        this.directions = parseDirections(options.get("--directions"));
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

    @SuppressWarnings({"PMD.UseConcurrentHashMap"})
    static Matrix parse(final List<String> args, final PrintStream out) throws RunConfig.Invalid {
        final Set<String> known = Set.of(
                "--connections-list",
                "--bodies-list",
                "--directions",
                "--transports",
                "--extended",
                "--plan",
                FIND_LIMIT,
                WARMUP_OPTION,
                MEASURE_OPTION,
                REPEAT_OPTION,
                "--output");
        final Set<String> flags = Set.of("--extended", "--plan", FIND_LIMIT);
        final Map<String, String> options = new HashMap<>();
        for (final Iterator<String> optionIterator = args.iterator(); optionIterator.hasNext(); ) {
            final String name = optionIterator.next();
            if (!known.contains(name) && !RunConfig.MATRIX_OPTIONS.contains(name)) {
                throw new RunConfig.Invalid("모르는 옵션 " + name);
            }
            if (flags.contains(name)) {
                options.put(name, "true");
            } else if (optionIterator.hasNext()) {
                Launch.put(options, name, optionIterator.next());
            } else {
                throw new RunConfig.Invalid(name + " 값이 없다");
            }
        }
        return new Matrix(options, out);
    }

    private static List<Direction> parseDirections(final @Nullable String raw) throws RunConfig.Invalid {
        final List<Direction> directions = new ArrayList<>();
        if (raw != null) {
            for (final String part : raw.split(",", -1)) {
                directions.add(Direction.parse(part.trim()));
            }
        }
        return directions;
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
                        connections,
                        bodies,
                        directions,
                        transports,
                        extended,
                        planOnly,
                        findLimit,
                        shared,
                        warmup,
                        measure,
                        repetitions,
                        output,
                        out))
                .run();
    }
}
