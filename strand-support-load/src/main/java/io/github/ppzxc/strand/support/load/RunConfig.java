package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

final class RunConfig {
    private static final String NIO_TRANSPORT = "nio";
    private static final String NETTY_TRANSPORT = "netty";
    private static final String STALL_OPTION = "--stall";
    private static final String SOAK_OPTION = "--soak";
    private static final String LEAK_DETECTION = "--leak-detection";
    private static final String SERVER_DELAY = "--server-delay";
    private static final String CONNECTIONS = "--connections";
    private static final String LOADGENS = "--loadgens";
    private static final String SLOW_LOADGEN = "--chaos-slow-loadgen";
    private static final String KILL_SERVER = "--chaos-kill-server-after";
    private static final String DELAY_AFTER = "--server-delay-after";
    private static final String PLAINTEXT_OPTION = "--plaintext";
    static final String INFLIGHT_OPTION = "--inflight";
    private static final String WARMUP_OPTION = "--warmup";
    private static final String MEASURE_OPTION = "--measure";
    static final String SEARCH_WARMUP = "--search-warmup";
    static final String SEARCH_MEASURE = "--search-measure";
    static final String PHASE_OPTION = "--phases";
    static final String REQUEST_LIMIT = "--request-limit";
    private static final String BODY_BYTES = "--body-bytes";
    private static final String REQUEST_BYTES = "--request-bytes";
    private static final String RESPONSE_BYTES = "--response-bytes";

    static final Set<String> TRANSPORTS = Set.of(NIO_TRANSPORT, NETTY_TRANSPORT);
    static final Set<String> MATRIX_OPTIONS = Set.of(
            SEARCH_WARMUP,
            SEARCH_MEASURE,
            Launch.SERVER_HOST,
            Launch.SERVER_LAUNCHER,
            Launch.LOADGEN_LAUNCHER,
            LOADGENS);

    final String transport;
    final int connections;
    private final Bodies bodies;
    final int requestBytes;
    final int responseBytes;
    final int largestBody;
    final int inflight;
    final Duration warmup;
    final Duration measure;
    final boolean openLoop;
    private final LoadRate loadRate;
    final List<LoadPhase> timedPhases;
    final List<LoadPhase> phases;
    final Duration measured;
    private final int requestsAllowed;
    final int repetitions;
    final double saturation;
    final boolean tls;
    final Launch launch;
    final int loadgens;
    private final Duration sendDelay;
    final long sendDelayNanos;
    final InetAddress serverHost;
    final String certificateName;
    final boolean stall;
    final boolean soak;
    final boolean sampled;
    final String leakDetection;
    final String binding;
    final String loadgenTransport;
    final Duration sampleInterval;
    final Duration idlePing;
    final Duration ackTimeout;
    final Duration maxWait;
    final boolean jfr;
    final @Nullable String asyncProfiler;
    final String profileDir;
    final Duration serverDelay;
    private final Duration delayAfter;
    final long delayAfterNanos;
    final @Nullable String output;
    final @Nullable Duration serverKillDelay;
    private final Duration searchWarmup;
    private final Duration searchMeasure;
    private final Map<String, String> given;

    enum LoadModelMode {
        CONFIGURED,
        CLOSED_OVERRIDE
    }

    private enum ZeroPolicy {
        ALLOW,
        REQUIRE_POSITIVE
    }

    private static final class LoadRate {
        private static final LoadRate DEFAULT = new LoadRate(0, 0);

        private final double requestsPerSecond;
        private final double fraction;

        LoadRate(final double requestsPerSecond, final double fraction) {
            this.requestsPerSecond = requestsPerSecond;
            this.fraction = fraction;
        }
    }

    static final class Invalid extends Exception {
        private static final long serialVersionUID = 1L;

        Invalid(final String message) {
            super(message);
        }

        Invalid(final String message, final Throwable cause) {
            super(message, cause);
        }
    }

    private RunConfig(final Map<String, String> options) throws Invalid {
        this.transport = options.getOrDefault("--transport", NIO_TRANSPORT);
        Parser.Transport.validateServerTransport(transport);
        this.connections = Parser.positiveInt(options, CONNECTIONS, 1);
        this.stall = options.containsKey(STALL_OPTION);
        this.soak = options.containsKey(SOAK_OPTION);
        this.leakDetection = Parser.leakDetection(options.get(LEAK_DETECTION), soak);
        this.binding = options.getOrDefault("--binding", "tcp");
        Parser.Transport.validateBinding(binding);
        this.loadgenTransport = options.getOrDefault("--loadgen-transport", NIO_TRANSPORT);
        Parser.Transport.validateLoadgenTransport(loadgenTransport);
        Parser.Transport.validateWebSocketTransport(binding, transport, loadgenTransport);
        this.sampleInterval = Parser.DurationParser.duration(
                options, "--sample-interval", Duration.ofSeconds(10), ZeroPolicy.REQUIRE_POSITIVE);

        this.bodies = Parser.bodies(options, stall ? 65_536 : 64);
        this.requestBytes = bodies.request();
        this.responseBytes = bodies.response();
        this.largestBody = bodies.largest();
        this.inflight = Parser.positiveInt(options, INFLIGHT_OPTION, stall ? 32 : 8);
        this.idlePing =
                Parser.DurationParser.duration(options, "--idle-ping", Duration.ofSeconds(30), ZeroPolicy.ALLOW);
        this.ackTimeout = Parser.DurationParser.duration(
                options, "--ack-timeout", Duration.ofSeconds(5), ZeroPolicy.REQUIRE_POSITIVE);
        this.maxWait = Parser.DurationParser.duration(
                options, "--max-wait", Duration.ofSeconds(60), ZeroPolicy.REQUIRE_POSITIVE);
        this.warmup = Parser.DurationParser.duration(options, WARMUP_OPTION, Duration.ofSeconds(30), ZeroPolicy.ALLOW);
        this.measure = Parser.DurationParser.duration(
                options, MEASURE_OPTION, Duration.ofSeconds(60), ZeroPolicy.REQUIRE_POSITIVE);
        this.openLoop = Parser.RateParser.openLoop(options);
        this.loadRate = Parser.RateParser.loadRate(options.get("--rate"), openLoop);
        this.timedPhases = options.containsKey(PHASE_OPTION) ? LoadPhase.parse(options.get(PHASE_OPTION)) : List.of();
        this.phases = timedPhases.isEmpty()
                ? List.of(new LoadPhase(LoadPhase.MEASURE, ratePerSecond(), measure))
                : timedPhases;
        this.measured = phases.stream().map(LoadPhase::duration).reduce(Duration.ZERO, Duration::plus);
        this.sampled = soak || !timedPhases.isEmpty();
        this.requestsAllowed = Parser.positiveInt(options, REQUEST_LIMIT, 0);
        this.repetitions = Parser.positiveInt(options, "--repetitions", 3);
        this.saturation = Parser.RateParser.saturation(options.get("--saturation"));
        this.serverDelay = Parser.DurationParser.duration(options, SERVER_DELAY, Duration.ZERO, ZeroPolicy.ALLOW);
        this.delayAfter = Parser.DurationParser.duration(options, DELAY_AFTER, Duration.ZERO, ZeroPolicy.ALLOW);
        this.delayAfterNanos = delayAfter.toNanos();
        this.tls = !options.containsKey(PLAINTEXT_OPTION);
        this.launch = new Launch(options);
        this.serverHost = launch.host();
        this.loadgens = Parser.positiveInt(options, LOADGENS, launch.loadgens());
        this.sendDelay = Parser.DurationParser.duration(options, SLOW_LOADGEN, Duration.ZERO, ZeroPolicy.ALLOW);
        this.sendDelayNanos = sendDelay.toNanos();
        this.certificateName = launch.certificateName();
        this.jfr = options.containsKey("--jfr");
        this.asyncProfiler = options.get("--async-profiler");
        this.profileDir = options.getOrDefault("--profile-dir", "strand-load-profiles");
        Parser.validateProfilers(jfr, asyncProfiler);
        Parser.validateResourceSampler();
        this.output = options.get("--output");
        this.serverKillDelay = Parser.optionalDuration(options, KILL_SERVER, ZeroPolicy.REQUIRE_POSITIVE);
        this.searchWarmup =
                Parser.DurationParser.duration(options, SEARCH_WARMUP, Duration.ofSeconds(5), ZeroPolicy.ALLOW);
        this.searchMeasure = Parser.DurationParser.duration(
                options, SEARCH_MEASURE, Duration.ofSeconds(15), ZeroPolicy.REQUIRE_POSITIVE);
        this.given = options;
    }

    static RunConfig parse(final List<String> args) throws Invalid {
        return Parser.parse(args);
    }

    RunConfig with(final String... nameValuePairs) throws Invalid {
        final Map<String, String> options = new ConcurrentHashMap<>(given);
        for (int i = 0; i < nameValuePairs.length; i += 2) {
            options.put(nameValuePairs[i], nameValuePairs[i + 1]);
        }
        return new RunConfig(options);
    }

    RunConfig searchStep(final int stepInflight) throws Invalid {
        return with(
                INFLIGHT_OPTION,
                String.valueOf(stepInflight),
                WARMUP_OPTION,
                searchWarmup.toMillis() + "ms",
                MEASURE_OPTION,
                searchMeasure.toMillis() + "ms");
    }

    private static final class Parser {
        private static final class Transport {
            private static void validateServerTransport(final String transport) throws Invalid {
                if (!TRANSPORTS.contains(transport)) {
                    throw new Invalid(
                            "--transport 값 '" + transport + "'을(를) 지원하지 않는다. 지원: " + new ArrayList<>(TRANSPORTS));
                }
            }

            private static void validateBinding(final String binding) throws Invalid {
                if (!Objects.equals(binding, "tcp") && !Objects.equals(binding, "websocket")) {
                    throw new Invalid("--binding 값 '" + binding + "'을(를) 지원하지 않는다. 지원: tcp, websocket");
                }
            }

            private static void validateLoadgenTransport(final String loadgenTransport) throws Invalid {
                if (!Objects.equals(loadgenTransport, NIO_TRANSPORT)
                        && !Objects.equals(loadgenTransport, NETTY_TRANSPORT)) {
                    throw new Invalid("--loadgen-transport 값 '" + loadgenTransport + "'을(를) 지원하지 않는다. 지원: nio, netty");
                }
            }

            private static void validateWebSocketTransport(
                    final String binding, final String transport, final String loadgenTransport) throws Invalid {
                if (Objects.equals(binding, "websocket")
                        && !(Objects.equals(transport, NETTY_TRANSPORT)
                                && Objects.equals(loadgenTransport, NETTY_TRANSPORT))) {
                    throw new Invalid(
                            "--binding websocket은 서버와 부하 생성기 모두 netty여야 한다(--transport netty --loadgen-transport netty, ADR 0007)");
                }
            }
        }

        private static final class RateParser {
            private static boolean openLoop(final Map<String, String> options) throws Invalid {
                final String model = options.getOrDefault("--load-model", "closed");
                if (!Objects.equals(model, "closed") && !Objects.equals(model, "open")) {
                    throw new Invalid("--load-model 값 '" + model + "'을(를) 지원하지 않는다. 지원: closed, open");
                }
                return Objects.equals(model, "open");
            }

            private static LoadRate loadRate(final @Nullable String raw, final boolean openLoop) throws Invalid {
                if (openLoop && raw == null) {
                    throw new Invalid("--load-model open에는 --rate(요청/초 또는 포화 처리량의 비율 예: 50%)가 필요하다");
                }
                if (!openLoop && raw != null) {
                    throw new Invalid("--rate는 --load-model open에서만 쓴다");
                }
                return raw == null ? LoadRate.DEFAULT : parseRateValue(raw);
            }

            private static LoadRate parseRateValue(final String raw) throws Invalid {
                return raw.endsWith("%") ? fractionRate(raw) : absoluteRate(raw);
            }

            private static LoadRate absoluteRate(final String raw) throws Invalid {
                try {
                    final double value = Double.parseDouble(raw);
                    if (Double.isNaN(value) || value <= 0 || Double.isInfinite(value)) {
                        throw new Invalid("--rate는 양수여야 한다: " + raw);
                    }
                    return new LoadRate(value, 0);
                } catch (NumberFormatException e) {
                    throw new Invalid("--rate는 숫자 또는 비율(예: 50%)이어야 한다: " + raw, e);
                }
            }

            private static LoadRate fractionRate(final String raw) throws Invalid {
                try {
                    final double value = Double.parseDouble(raw.substring(0, raw.length() - 1)) / 100.0;
                    if (!(value > 0 && value <= 1.0)) {
                        throw new Invalid("--rate 비율은 0 초과 100% 이하여야 한다: " + raw);
                    }
                    return new LoadRate(0, value);
                } catch (NumberFormatException e) {
                    throw new Invalid("--rate는 숫자 또는 비율(예: 50%)이어야 한다: " + raw, e);
                }
            }

            private static double saturation(final @Nullable String raw) throws Invalid {
                return raw == null ? 0 : positiveSaturation(raw);
            }

            private static double positiveSaturation(final String raw) throws Invalid {
                try {
                    final double value = Double.parseDouble(raw);
                    if (Double.isNaN(value) || value <= 0 || Double.isInfinite(value)) {
                        throw new Invalid("--saturation은 양수여야 한다: " + raw);
                    }
                    return value;
                } catch (NumberFormatException e) {
                    throw new Invalid("--saturation은 숫자여야 한다: " + raw, e);
                }
            }
        }

        private static String leakDetection(final @Nullable String raw, final boolean soak) throws Invalid {
            if (raw != null && !soak) {
                throw new Invalid(LEAK_DETECTION + "은 soak에서만 쓴다");
            }
            final String level = raw == null ? "simple" : raw;
            if (!Set.of("simple", "paranoid").contains(level)) {
                throw new Invalid(LEAK_DETECTION + " 값 '" + level + "'을(를) 지원하지 않는다. 지원: simple, paranoid");
            }
            return level;
        }

        private static void validateProfilers(final boolean jfr, final @Nullable String asyncProfiler) throws Invalid {
            if (jfr && ModuleLayer.boot().findModule("jdk.jfr").isEmpty()) {
                throw new Invalid("--jfr: 이 JVM에는 JFR(jdk.jfr 모듈)이 없다. JFR이 있는 JDK로 실행한다");
            }
            if (asyncProfiler != null && !Files.isRegularFile(Paths.get(asyncProfiler))) {
                throw new Invalid("--async-profiler 라이브러리를 찾을 수 없다: " + asyncProfiler
                        + " (async-profiler는 선택 사항이다. 받은 libasyncProfiler 경로를 주거나 옵션을 뺀다)");
            }
        }

        private static void validateResourceSampler() throws Invalid {
            final String unavailable = ResourceSampler.unavailableReason();
            if (unavailable != null) {
                throw new Invalid(unavailable);
            }
        }

        private static @Nullable Duration optionalDuration(
                final Map<String, String> options, final String name, final ZeroPolicy zeroPolicy) throws Invalid {
            final String raw = options.get(name);
            return raw == null ? null : DurationParser.parseDuration(name, raw, zeroPolicy);
        }

        static RunConfig parse(final List<String> args) throws Invalid {
            final Set<String> known = Set.of(
                    "--transport",
                    CONNECTIONS,
                    BODY_BYTES,
                    REQUEST_BYTES,
                    RESPONSE_BYTES,
                    INFLIGHT_OPTION,
                    REQUEST_LIMIT,
                    PHASE_OPTION,
                    SEARCH_WARMUP,
                    SEARCH_MEASURE,
                    WARMUP_OPTION,
                    MEASURE_OPTION,
                    "--output",
                    KILL_SERVER,
                    LOADGENS,
                    SLOW_LOADGEN,
                    "--load-model",
                    "--rate",
                    "--repetitions",
                    SERVER_DELAY,
                    DELAY_AFTER,
                    "--saturation",
                    STALL_OPTION,
                    SOAK_OPTION,
                    LEAK_DETECTION,
                    "--binding",
                    "--loadgen-transport",
                    "--sample-interval",
                    "--idle-ping",
                    "--ack-timeout",
                    "--max-wait",
                    "--jfr",
                    "--profile-dir",
                    "--async-profiler",
                    PLAINTEXT_OPTION,
                    Launch.SERVER_HOST,
                    Launch.SERVER_LAUNCHER,
                    Launch.LOADGEN_LAUNCHER);
            final Map<String, String> options = new ConcurrentHashMap<>();
            final Set<String> flags = Set.of(PLAINTEXT_OPTION, "--jfr", STALL_OPTION, SOAK_OPTION);
            for (final Iterator<String> optionIterator = args.iterator(); optionIterator.hasNext(); ) {
                final String name = optionIterator.next();
                if (!known.contains(name)) {
                    throw new Invalid("모르는 옵션 " + name + ". 지원: "
                            + known.stream().sorted().toList());
                }
                if (flags.contains(name)) {
                    options.put(name, "true");
                    continue;
                }
                if (!optionIterator.hasNext()) {
                    throw new Invalid(name + " 값이 없다");
                }
                Launch.put(options, name, optionIterator.next());
            }
            final RunConfig config = new RunConfig(options);
            LaunchRules.check(config, config.launch);
            return config;
        }

        private static Bodies bodies(final Map<String, String> options, final int fallback) throws Invalid {
            final boolean split = options.containsKey(REQUEST_BYTES) || options.containsKey(RESPONSE_BYTES);
            if (split && options.containsKey(BODY_BYTES)) {
                throw new Invalid("--body-bytes는 --request-bytes, --response-bytes와 함께 쓸 수 없다");
            }
            final int size = bodySize(options, BODY_BYTES, fallback);
            return new Bodies(bodySize(options, REQUEST_BYTES, size), bodySize(options, RESPONSE_BYTES, size));
        }

        private static int bodySize(final Map<String, String> options, final String name, final int fallback)
                throws Invalid {
            final int size = positiveInt(options, name, fallback);
            if (size > Bodies.MAX_BYTES) {
                throw new Invalid(name + "은(는) " + Bodies.MAX_BYTES
                        + " 이하여야 한다(규격의 max_frame_size 상한 1MiB에서 프레임 헤더를 뺀 값): " + size);
            }
            return size;
        }

        private static int positiveInt(final Map<String, String> options, final String name, final int fallback)
                throws Invalid {
            final String raw = options.get(name);
            return raw == null ? fallback : positiveIntValue(name, raw);
        }

        private static int positiveIntValue(final String name, final String raw) throws Invalid {
            try {
                final int value = Integer.parseInt(raw);
                if (value <= 0) {
                    throw new Invalid(name + "은(는) 1 이상이어야 한다: " + raw);
                }
                return value;
            } catch (NumberFormatException e) {
                throw new Invalid(name + "은(는) 정수여야 한다: " + raw, e);
            }
        }

        private static final class DurationParser {
            private static Duration duration(
                    final Map<String, String> options,
                    final String name,
                    final Duration fallback,
                    final ZeroPolicy zeroPolicy)
                    throws Invalid {
                final String raw = options.get(name);
                return raw == null ? fallback : parseDuration(name, raw, zeroPolicy);
            }

            private static Duration parseDuration(final String name, final String raw, final ZeroPolicy zeroPolicy)
                    throws Invalid {
                return parseDurationValue(name, raw, durationParts(name, raw), zeroPolicy);
            }

            private static final class DurationParts {
                private final long multiplierMillis;
                private final int suffixLength;

                private DurationParts(final long multiplierMillis, final int suffixLength) {
                    this.multiplierMillis = multiplierMillis;
                    this.suffixLength = suffixLength;
                }
            }

            private static DurationParts durationParts(final String name, final String raw) throws Invalid {
                if (raw.endsWith("ms")) {
                    return new DurationParts(1, 2);
                }
                if (raw.endsWith("s")) {
                    return new DurationParts(1_000, 1);
                }
                if (raw.endsWith("m")) {
                    return new DurationParts(60_000, 1);
                }
                throw new Invalid(name + " 시간 형식이 아니다(예: 500ms, 30s, 2m): " + raw);
            }

            private static Duration parseDurationValue(
                    final String name, final String raw, final DurationParts parts, final ZeroPolicy zeroPolicy)
                    throws Invalid {
                try {
                    final long value = Long.parseLong(raw.substring(0, raw.length() - parts.suffixLength));
                    if (value < 0 || (value == 0 && zeroPolicy == ZeroPolicy.REQUIRE_POSITIVE)) {
                        throw new Invalid(
                                name + "은(는) " + (zeroPolicy == ZeroPolicy.ALLOW ? "0 이상" : "양수") + "여야 한다: " + raw);
                    }
                    return Duration.ofMillis(Math.multiplyExact(value, parts.multiplierMillis));
                } catch (NumberFormatException | ArithmeticException e) {
                    throw new Invalid(name + " 시간 형식이 아니다(예: 500ms, 30s, 2m): " + raw, e);
                }
            }
        }
    }

    void addBodiesTo(final JsonObject json) {
        bodies.addTo(json);
    }

    int requestLimit() {
        return requestsAllowed > 0 ? requestsAllowed : 2 * effectiveInflight();
    }

    int effectiveInflight() {
        return openLoop ? Math.max(inflight, 1024) : inflight;
    }

    double ratePerSecond() {
        return loadRate.requestsPerSecond;
    }

    double rateFraction() {
        return loadRate.fraction;
    }

    List<String> loadgenArgs(
            final int index, final double resolvedRate, final LoadModelMode loadModelMode, final int port)
            throws Invalid {
        final int share = connections / loadgens + (index < connections % loadgens ? 1 : 0);
        final double fraction = (double) share / connections;
        final RunConfig part = with(
                CONNECTIONS,
                String.valueOf(share),
                LOADGENS,
                "1",
                SLOW_LOADGEN,
                (index == loadgens - 1 ? sendDelay.toMillis() : 0) + "ms");
        final List<String> args = new ArrayList<>(part.childArgs(resolvedRate * fraction, loadModelMode));
        if (!timedPhases.isEmpty()) {
            args.addAll(List.of(PHASE_OPTION, LoadPhase.format(timedPhases, fraction)));
        }
        args.addAll(List.of("--port", String.valueOf(port)));
        return args;
    }

    List<String> childArgs(final double resolvedRate, final LoadModelMode loadModelMode) {
        final List<String> args = new ArrayList<>(Arrays.asList(
                "--transport",
                transport,
                CONNECTIONS,
                String.valueOf(connections),
                REQUEST_BYTES,
                String.valueOf(requestBytes),
                RESPONSE_BYTES,
                String.valueOf(responseBytes),
                INFLIGHT_OPTION,
                String.valueOf(inflight),
                WARMUP_OPTION,
                warmup.toMillis() + "ms",
                MEASURE_OPTION,
                measure.toMillis() + "ms",
                SERVER_DELAY,
                serverDelay.toMillis() + "ms",
                DELAY_AFTER,
                delayAfter.toMillis() + "ms",
                "--idle-ping",
                idlePing.toMillis() + "ms",
                "--ack-timeout",
                ackTimeout.toMillis() + "ms",
                LOADGENS,
                String.valueOf(loadgens),
                SLOW_LOADGEN,
                sendDelay.toMillis() + "ms"));
        if (stall) {
            args.add(STALL_OPTION);
        }
        if (requestsAllowed > 0) {
            args.addAll(List.of(REQUEST_LIMIT, String.valueOf(requestsAllowed)));
        }
        args.addAll(List.of("--binding", binding, "--loadgen-transport", loadgenTransport));
        if (soak) {
            args.addAll(List.of(SOAK_OPTION, "--sample-interval", sampleInterval.toMillis() + "ms"));
        }
        args.addAll(launch.childArgs());
        if (!tls) {
            args.add(PLAINTEXT_OPTION);
        }
        if (openLoop && loadModelMode == LoadModelMode.CONFIGURED) {
            args.addAll(List.of("--load-model", "open", "--rate", Double.toString(resolvedRate)));
        }
        return args;
    }
}
