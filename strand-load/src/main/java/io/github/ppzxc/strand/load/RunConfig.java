package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.PolicyException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class RunConfig {
    private static final String NIO_TRANSPORT = "nio";
    private static final String NETTY_TRANSPORT = "netty";
    private static final String STALL_OPTION = "--stall";
    private static final String SOAK_OPTION = "--soak";
    private static final String SERVER_DELAY = "--server-delay";
    private static final String PLAINTEXT_OPTION = "--plaintext";
    private static final String CHILD_OPTION = "--child";

    static final Set<String> TRANSPORTS = Set.of(NIO_TRANSPORT, NETTY_TRANSPORT);

    final String transport;
    final int connections;
    final int bodyBytes;
    final int inflight;
    final Duration warmup;
    final Duration measure;
    final boolean openLoop;
    private final LoadRate loadRate;
    final int repetitions;
    final double saturation;
    final boolean tls;
    final @Nullable String keystore;
    final boolean stall;
    final boolean soak;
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
    final @Nullable String output;
    final @Nullable Duration serverKillDelay;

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
        this.connections = Parser.positiveInt(options, "--connections", 1);
        this.stall = options.containsKey(STALL_OPTION);
        this.soak = options.containsKey(SOAK_OPTION);
        this.binding = options.getOrDefault("--binding", "tcp");
        Parser.Transport.validateBinding(binding);
        this.loadgenTransport = options.getOrDefault("--loadgen-transport", NIO_TRANSPORT);
        Parser.Transport.validateLoadgenTransport(loadgenTransport);
        Parser.Transport.validateWebSocketTransport(binding, transport, loadgenTransport);
        this.sampleInterval = Parser.DurationParser.duration(
                options, "--sample-interval", Duration.ofSeconds(10), ZeroPolicy.REQUIRE_POSITIVE);

        this.bodyBytes = Parser.positiveInt(options, "--body-bytes", stall ? 65_536 : 64);
        this.inflight = Parser.positiveInt(options, "--inflight", stall ? 32 : 8);
        this.idlePing =
                Parser.DurationParser.duration(options, "--idle-ping", Duration.ofSeconds(30), ZeroPolicy.ALLOW);
        this.ackTimeout = Parser.DurationParser.duration(
                options, "--ack-timeout", Duration.ofSeconds(5), ZeroPolicy.REQUIRE_POSITIVE);
        this.maxWait = Parser.DurationParser.duration(
                options, "--max-wait", Duration.ofSeconds(60), ZeroPolicy.REQUIRE_POSITIVE);
        this.warmup = Parser.DurationParser.duration(options, "--warmup", Duration.ofSeconds(30), ZeroPolicy.ALLOW);
        this.measure = Parser.DurationParser.duration(
                options, "--measure", Duration.ofSeconds(60), ZeroPolicy.REQUIRE_POSITIVE);
        this.openLoop = Parser.RateParser.openLoop(options);
        this.loadRate = Parser.RateParser.loadRate(options.get("--rate"), openLoop);
        this.repetitions = Parser.positiveInt(options, "--repetitions", 3);
        this.saturation = Parser.RateParser.saturation(options.get("--saturation"));
        this.serverDelay = Parser.DurationParser.duration(options, SERVER_DELAY, Duration.ZERO, ZeroPolicy.ALLOW);
        this.tls = !options.containsKey(PLAINTEXT_OPTION);
        this.keystore = options.get("--keystore");
        Parser.Transport.validateChildKeystore(tls, keystore, options.containsKey(CHILD_OPTION));
        this.jfr = options.containsKey("--jfr");
        this.asyncProfiler = options.get("--async-profiler");
        this.profileDir = options.getOrDefault("--profile-dir", "strand-load-profiles");
        Parser.validateProfilers(jfr, asyncProfiler);
        Parser.validateResourceSampler();
        this.output = options.get("--output");
        this.serverKillDelay =
                Parser.optionalDuration(options, "--chaos-kill-server-after", ZeroPolicy.REQUIRE_POSITIVE);
    }

    static RunConfig parse(final List<String> args) throws Invalid {
        return Parser.parse(args);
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

            private static void validateChildKeystore(
                    final boolean tls, final @Nullable String keystore, final boolean child) throws Invalid {
                if (tls && keystore == null && child) {
                    throw new Invalid("자식 프로세스에 --keystore가 없다");
                }
            }
        }

        private static final class RateParser {
            @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
            @PolicyException(
                    rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                    reason =
                            "Error Prone InitializeInline requires the selected load model to initialize at its declaration before validation.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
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

            @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
            @PolicyException(
                    rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                    reason =
                            "Error Prone InitializeInline requires the parsed rate to initialize at its declaration before range validation.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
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

            @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
            @PolicyException(
                    rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                    reason =
                            "Error Prone InitializeInline requires the parsed fraction to initialize at its declaration before range validation.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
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

            @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
            @PolicyException(
                    rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                    reason =
                            "Error Prone InitializeInline requires the parsed saturation value before its range check.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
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

        private static void validateProfilers(final boolean jfr, final @Nullable String asyncProfiler) throws Invalid {
            if (jfr && ModuleLayer.boot().findModule("jdk.jfr").isEmpty()) {
                throw new Invalid("--jfr: 이 JVM에는 JFR(jdk.jfr 모듈)이 없다. JFR이 있는 JDK로 실행한다");
            }
            if (asyncProfiler != null && !Files.isRegularFile(Paths.get(asyncProfiler))) {
                throw new Invalid("--async-profiler 라이브러리를 찾을 수 없다: " + asyncProfiler
                        + " (async-profiler는 선택 사항이다. 받은 libasyncProfiler 경로를 주거나 옵션을 뺀다)");
            }
        }

        @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
        @PolicyException(
                rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                reason =
                        "Error Prone InitializeInline keeps one sampler availability result beside the single availability probe.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private static void validateResourceSampler() throws Invalid {
            final String unavailable = ResourceSampler.unavailableReason();
            if (unavailable != null) {
                throw new Invalid(unavailable);
            }
        }

        @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
        @PolicyException(
                rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                reason =
                        "Error Prone InitializeInline keeps the option value beside its single map lookup before parsing.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private static @Nullable Duration optionalDuration(
                final Map<String, String> options, final String name, final ZeroPolicy zeroPolicy) throws Invalid {
            final String raw = options.get(name);
            return raw == null ? null : DurationParser.parseDuration(name, raw, zeroPolicy);
        }

        @SuppressWarnings("InitializeInline")
        @PolicyException(
                rule = "InitializeInline",
                reason =
                        "PMD requires uninitialized locals at block start; command options must remain validated in encounter order.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        static RunConfig parse(final List<String> args) throws Invalid {
            final Set<String> known;
            final Map<String, String> options;
            final Set<String> flags;
            known = Set.of(
                    "--transport",
                    "--connections",
                    "--body-bytes",
                    "--inflight",
                    "--warmup",
                    "--measure",
                    "--output",
                    "--chaos-kill-server-after",
                    "--load-model",
                    "--rate",
                    "--repetitions",
                    SERVER_DELAY,
                    "--saturation",
                    STALL_OPTION,
                    SOAK_OPTION,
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
                    "--keystore",
                    CHILD_OPTION);
            options = new HashMap<>();
            flags = Set.of(PLAINTEXT_OPTION, CHILD_OPTION, "--jfr", STALL_OPTION, SOAK_OPTION);
            for (final Iterator<String> optionIterator = args.iterator(); optionIterator.hasNext(); ) {
                final String name;
                name = optionIterator.next();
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
                options.put(name, optionIterator.next());
            }
            return new RunConfig(options);
        }

        @SuppressWarnings("InitializeInline")
        @PolicyException(
                rule = "InitializeInline",
                reason =
                        "PMD requires uninitialized locals at block start; integer conversion follows the absent-value fallback check.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private static int positiveInt(final Map<String, String> options, final String name, final int fallback)
                throws Invalid {
            final String raw;
            raw = options.get(name);
            return raw == null ? fallback : positiveIntValue(name, raw);
        }

        @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
        @PolicyException(
                rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                reason = "Error Prone InitializeInline requires the parsed integer value before its positivity check.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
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
            @SuppressWarnings("InitializeInline")
            @PolicyException(
                    rule = "InitializeInline",
                    reason =
                            "PMD requires uninitialized locals at block start; optional durations are assigned before their fallback branch.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            private static Duration duration(
                    final Map<String, String> options,
                    final String name,
                    final Duration fallback,
                    final ZeroPolicy zeroPolicy)
                    throws Invalid {
                final String raw;
                raw = options.get(name);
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

            @SuppressWarnings("InitializeInline")
            @PolicyException(
                    rule = "InitializeInline",
                    reason =
                            "PMD requires uninitialized locals at block start; duration unit selects one multiplier before parsing.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
            private static DurationParts durationParts(final String name, final String raw) throws Invalid {
                final DurationParts parts;
                if (raw.endsWith("ms")) {
                    parts = new DurationParts(1, 2);
                } else if (raw.endsWith("s")) {
                    parts = new DurationParts(1_000, 1);
                } else if (raw.endsWith("m")) {
                    parts = new DurationParts(60_000, 1);
                } else {
                    throw new Invalid(name + " 시간 형식이 아니다(예: 500ms, 30s, 2m): " + raw);
                }
                return parts;
            }

            @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
            @PolicyException(
                    rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
                    reason =
                            "Error Prone InitializeInline requires the parsed duration value at its declaration before range and overflow checks.",
                    approvedBy = "ppzxc (#512)",
                    reviewBy = "2027-02-23")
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

    int requestLimit() {
        return 2 * effectiveInflight();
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

    @SuppressWarnings("InitializeInline")
    @PolicyException(
            rule = "InitializeInline",
            reason =
                    "PMD requires uninitialized locals at block start; child arguments are assembled before conditional flags are appended.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    List<String> childArgs(final double resolvedRate, final LoadModelMode loadModelMode, final String keystorePath) {
        final List<String> args;
        args = new ArrayList<>(Arrays.asList(
                "--transport",
                transport,
                "--connections",
                String.valueOf(connections),
                "--body-bytes",
                String.valueOf(bodyBytes),
                "--inflight",
                String.valueOf(inflight),
                "--warmup",
                warmup.toMillis() + "ms",
                "--measure",
                measure.toMillis() + "ms",
                SERVER_DELAY,
                serverDelay.toMillis() + "ms",
                "--idle-ping",
                idlePing.toMillis() + "ms",
                "--ack-timeout",
                ackTimeout.toMillis() + "ms"));
        if (stall) {
            args.add(STALL_OPTION);
        }
        args.addAll(List.of("--binding", binding, "--loadgen-transport", loadgenTransport));
        if (soak) {
            args.addAll(List.of(SOAK_OPTION, "--sample-interval", sampleInterval.toMillis() + "ms"));
        }
        args.add(CHILD_OPTION);
        if (tls) {
            args.addAll(List.of("--keystore", keystorePath));
        } else {
            args.add(PLAINTEXT_OPTION);
        }
        if (openLoop && loadModelMode == LoadModelMode.CONFIGURED) {
            args.addAll(List.of("--load-model", "open", "--rate", Double.toString(resolvedRate)));
        }
        return args;
    }
}
