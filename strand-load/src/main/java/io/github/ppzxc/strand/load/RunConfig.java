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
    private static final String TRANSPORT_NIO = "nio";
    private static final String TRANSPORT_NETTY = "netty";
    private static final String OPTION_STALL = "--stall";
    private static final String OPTION_SOAK = "--soak";
    private static final String OPTION_DELAY = "--server-delay";
    private static final String OPTION_PLAINTEXT = "--plaintext";
    private static final String OPTION_CHILD = "--child";

    static final Set<String> TRANSPORTS = Set.of(TRANSPORT_NIO, TRANSPORT_NETTY);

    final String transport;
    final int connections;
    final int bodyBytes;
    final int inflight;
    final Duration warmup;
    final Duration measure;
    final boolean openLoop;
    final double rate;
    final double rateFraction;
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
    final @Nullable Duration killServerAfter;

    enum LoadModelMode {
        CONFIGURED,
        CLOSED_OVERRIDE
    }

    private enum ZeroPolicy {
        ALLOW,
        REQUIRE_POSITIVE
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
        this.transport = options.getOrDefault("--transport", TRANSPORT_NIO);
        if (!TRANSPORTS.contains(transport)) {
            throw new Invalid("--transport 값 '" + transport + "'을(를) 지원하지 않는다. 지원: " + new ArrayList<>(TRANSPORTS));
        }
        this.connections = positiveInt(options, "--connections", 1);
        this.stall = options.containsKey(OPTION_STALL);
        this.soak = options.containsKey(OPTION_SOAK);
        this.binding = options.getOrDefault("--binding", "tcp");
        if (!Objects.equals(binding, "tcp") && !Objects.equals(binding, "websocket")) {
            throw new Invalid("--binding 값 '" + binding + "'을(를) 지원하지 않는다. 지원: tcp, websocket");
        }
        this.loadgenTransport = options.getOrDefault("--loadgen-transport", TRANSPORT_NIO);
        if (!Objects.equals(loadgenTransport, TRANSPORT_NIO) && !Objects.equals(loadgenTransport, TRANSPORT_NETTY)) {
            throw new Invalid("--loadgen-transport 값 '" + loadgenTransport + "'을(를) 지원하지 않는다. 지원: nio, netty");
        }
        if (Objects.equals(binding, "websocket")
                && !(Objects.equals(transport, TRANSPORT_NETTY) && Objects.equals(loadgenTransport, TRANSPORT_NETTY))) {
            throw new Invalid(
                    "--binding websocket은 서버와 부하 생성기 모두 netty여야 한다(--transport netty --loadgen-transport netty, ADR 0007)");
        }
        this.sampleInterval =
                duration(options, "--sample-interval", Duration.ofSeconds(10), ZeroPolicy.REQUIRE_POSITIVE);

        this.bodyBytes = positiveInt(options, "--body-bytes", stall ? 65_536 : 64);
        this.inflight = positiveInt(options, "--inflight", stall ? 32 : 8);
        this.idlePing = duration(options, "--idle-ping", Duration.ofSeconds(30), ZeroPolicy.ALLOW);
        this.ackTimeout = duration(options, "--ack-timeout", Duration.ofSeconds(5), ZeroPolicy.REQUIRE_POSITIVE);
        this.maxWait = duration(options, "--max-wait", Duration.ofSeconds(60), ZeroPolicy.REQUIRE_POSITIVE);
        this.warmup = duration(options, "--warmup", Duration.ofSeconds(30), ZeroPolicy.ALLOW);
        this.measure = duration(options, "--measure", Duration.ofSeconds(60), ZeroPolicy.REQUIRE_POSITIVE);
        final String model = options.getOrDefault("--load-model", "closed");
        if (!Objects.equals(model, "closed") && !Objects.equals(model, "open")) {
            throw new Invalid("--load-model 값 '" + model + "'을(를) 지원하지 않는다. 지원: closed, open");
        }
        this.openLoop = Objects.equals(model, "open");
        final String rawRate = options.get("--rate");
        if (openLoop && rawRate == null) {
            throw new Invalid("--load-model open에는 --rate(요청/초 또는 포화 처리량의 비율 예: 50%)가 필요하다");
        }
        if (!openLoop && rawRate != null) {
            throw new Invalid("--rate는 --load-model open에서만 쓴다");
        }
        double parsedRate = 0;
        double parsedFraction = 0;
        if (rawRate != null) {
            try {
                if (rawRate.endsWith("%")) {
                    parsedFraction = Double.parseDouble(rawRate.substring(0, rawRate.length() - 1)) / 100.0;
                    if (!(parsedFraction > 0 && parsedFraction <= 1.0)) {
                        throw new Invalid("--rate 비율은 0 초과 100% 이하여야 한다: " + rawRate);
                    }
                } else {
                    parsedRate = Double.parseDouble(rawRate);
                    if (parsedRate <= 0 || Double.isNaN(parsedRate) || Double.isInfinite(parsedRate)) {
                        throw new Invalid("--rate는 양수여야 한다: " + rawRate);
                    }
                }
            } catch (NumberFormatException e) {
                throw new Invalid("--rate는 숫자 또는 비율(예: 50%)이어야 한다: " + rawRate, e);
            }
        }
        this.rate = parsedRate;
        this.rateFraction = parsedFraction;
        this.repetitions = positiveInt(options, "--repetitions", 3);
        final String sat = options.get("--saturation");
        double parsedSaturation = 0;
        if (sat != null) {
            try {
                parsedSaturation = Double.parseDouble(sat);
            } catch (NumberFormatException e) {
                throw new Invalid("--saturation은 숫자여야 한다: " + sat, e);
            }
            if (parsedSaturation <= 0 || Double.isNaN(parsedSaturation) || Double.isInfinite(parsedSaturation)) {
                throw new Invalid("--saturation은 양수여야 한다: " + sat);
            }
        }
        this.saturation = parsedSaturation;
        final String delay = options.get(OPTION_DELAY);
        this.serverDelay = delay == null ? Duration.ZERO : parseDuration(OPTION_DELAY, delay, ZeroPolicy.ALLOW);
        this.tls = !options.containsKey(OPTION_PLAINTEXT);
        this.keystore = options.get("--keystore");
        if (tls && keystore == null && options.containsKey(OPTION_CHILD)) {
            throw new Invalid("자식 프로세스에 --keystore가 없다");
        }
        this.jfr = options.containsKey("--jfr");
        this.asyncProfiler = options.get("--async-profiler");
        this.profileDir = options.getOrDefault("--profile-dir", "strand-load-profiles");
        if (jfr && ModuleLayer.boot().findModule("jdk.jfr").isEmpty()) {
            throw new Invalid("--jfr: 이 JVM에는 JFR(jdk.jfr 모듈)이 없다. JFR이 있는 JDK로 실행한다");
        }
        if (asyncProfiler != null && !Files.isRegularFile(Paths.get(asyncProfiler))) {
            throw new Invalid("--async-profiler 라이브러리를 찾을 수 없다: " + asyncProfiler
                    + " (async-profiler는 선택 사항이다. 받은 libasyncProfiler 경로를 주거나 옵션을 뺀다)");
        }
        final String unavailable = ResourceSampler.unavailableReason();
        if (unavailable != null) {
            throw new Invalid(unavailable);
        }
        this.output = options.get("--output");
        final String chaos = options.get("--chaos-kill-server-after");
        this.killServerAfter =
                chaos == null ? null : parseDuration("--chaos-kill-server-after", chaos, ZeroPolicy.REQUIRE_POSITIVE);
    }

    long warmupNanos() {
        return warmup.toNanos();
    }

    long warmupMillis() {
        return warmup.toMillis();
    }

    long measureNanos() {
        return measure.toNanos();
    }

    long measureMillis() {
        return measure.toMillis();
    }

    long sampleIntervalNanos() {
        return sampleInterval.toNanos();
    }

    long sampleIntervalMillis() {
        return sampleInterval.toMillis();
    }

    long idlePingMillis() {
        return idlePing.toMillis();
    }

    long ackTimeoutMillis() {
        return ackTimeout.toMillis();
    }

    long maxWaitNanos() {
        return maxWait.toNanos();
    }

    long maxWaitMillis() {
        return maxWait.toMillis();
    }

    long serverDelayNanos() {
        return serverDelay.toNanos();
    }

    long serverDelayMillis() {
        return serverDelay.toMillis();
    }

    long loadgenLimitNanos() {
        return warmup.plus(measure).plus(Duration.ofMinutes(2)).toNanos();
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The options map is local to single-threaded command-line parsing.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static RunConfig parse(final List<String> args) throws Invalid {
        final Set<String> known = Set.of(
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
                OPTION_DELAY,
                "--saturation",
                OPTION_STALL,
                OPTION_SOAK,
                "--binding",
                "--loadgen-transport",
                "--sample-interval",
                "--idle-ping",
                "--ack-timeout",
                "--max-wait",
                "--jfr",
                "--profile-dir",
                "--async-profiler",
                OPTION_PLAINTEXT,
                "--keystore",
                OPTION_CHILD);
        final Map<String, String> options = new HashMap<>();
        final Set<String> flags = Set.of(OPTION_PLAINTEXT, OPTION_CHILD, "--jfr", OPTION_STALL, OPTION_SOAK);
        final Iterator<String> arguments = args.iterator();
        while (arguments.hasNext()) {
            final String name = arguments.next();
            if (!known.contains(name)) {
                throw new Invalid(
                        "모르는 옵션 " + name + ". 지원: " + known.stream().sorted().toList());
            }
            if (flags.contains(name)) {
                options.put(name, "true");
                continue;
            }
            if (!arguments.hasNext()) {
                throw new Invalid(name + " 값이 없다");
            }
            options.put(name, arguments.next());
        }
        return new RunConfig(options);
    }

    private static int positiveInt(final Map<String, String> options, final String name, final int fallback)
            throws Invalid {
        final String raw = options.get(name);
        int value = fallback;
        if (raw != null) {
            try {
                value = Integer.parseInt(raw);
                if (value <= 0) {
                    throw new Invalid(name + "은(는) 1 이상이어야 한다: " + raw);
                }
            } catch (NumberFormatException e) {
                throw new Invalid(name + "은(는) 정수여야 한다: " + raw, e);
            }
        }
        return value;
    }

    private static Duration duration(
            final Map<String, String> options, final String name, final Duration fallback, final ZeroPolicy zeroPolicy)
            throws Invalid {
        final String raw = options.get(name);
        return raw == null ? fallback : parseDuration(name, raw, zeroPolicy);
    }

    private static Duration parseDuration(final String name, final String raw, final ZeroPolicy zeroPolicy)
            throws Invalid {
        final long multiplierMillis;
        final String number;
        if (raw.endsWith("ms")) {
            multiplierMillis = 1;
            number = raw.substring(0, raw.length() - 2);
        } else if (raw.endsWith("s")) {
            multiplierMillis = 1_000;
            number = raw.substring(0, raw.length() - 1);
        } else if (raw.endsWith("m")) {
            multiplierMillis = 60_000;
            number = raw.substring(0, raw.length() - 1);
        } else {
            throw new Invalid(name + " 시간 형식이 아니다(예: 500ms, 30s, 2m): " + raw);
        }
        try {
            final long value = Long.parseLong(number);
            if (value < 0 || (value == 0 && zeroPolicy == ZeroPolicy.REQUIRE_POSITIVE)) {
                throw new Invalid(name + "은(는) " + (zeroPolicy == ZeroPolicy.ALLOW ? "0 이상" : "양수") + "여야 한다: " + raw);
            }
            return Duration.ofMillis(Math.multiplyExact(value, multiplierMillis));
        } catch (NumberFormatException | ArithmeticException e) {
            throw new Invalid(name + " 시간 형식이 아니다(예: 500ms, 30s, 2m): " + raw, e);
        }
    }

    int requestLimit() {
        return 2 * effectiveInflight();
    }

    int effectiveInflight() {
        return openLoop ? Math.max(inflight, 1024) : inflight;
    }

    List<String> childArgs(final double resolvedRate, final LoadModelMode loadModelMode, final String keystorePath) {
        final List<String> args = new ArrayList<>(Arrays.asList(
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
                OPTION_DELAY,
                serverDelay.toMillis() + "ms",
                "--idle-ping",
                idlePing.toMillis() + "ms",
                "--ack-timeout",
                ackTimeout.toMillis() + "ms"));
        if (stall) {
            args.add(OPTION_STALL);
        }
        args.addAll(List.of("--binding", binding, "--loadgen-transport", loadgenTransport));
        if (soak) {
            args.addAll(List.of(OPTION_SOAK, "--sample-interval", sampleInterval.toMillis() + "ms"));
        }
        args.add(OPTION_CHILD);
        if (tls) {
            args.addAll(List.of("--keystore", keystorePath));
        } else {
            args.add(OPTION_PLAINTEXT);
        }
        if (openLoop && loadModelMode == LoadModelMode.CONFIGURED) {
            args.addAll(List.of("--load-model", "open", "--rate", Double.toString(resolvedRate)));
        }
        return args;
    }
}
