package io.github.ppzxc.strand.support.load;

import java.io.IOException;
import java.io.PrintStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

final class LoadOverloadCommand {
    private static final String OVERLOAD_RATE = "--overload-rate";
    private static final String SAMPLE_INTERVAL = "--sample-interval";
    private static final double FULL_RATE = 1;
    private static final long PHASE_SECONDS = 5;

    private LoadOverloadCommand() {}

    static int run(final List<String> args, final PrintStream out)
            throws IOException, InterruptedException, Orchestrator.RunFailed, RunConfig.Invalid {
        final List<String> options = new ArrayList<>(args);
        final double fraction = overloadFraction(options);
        if (!options.contains(SAMPLE_INTERVAL)) {
            options.addAll(List.of(SAMPLE_INTERVAL, "1s"));
        }
        final RunConfig config = RunConfig.parse(options);
        if (config.openLoop) {
            throw new RunConfig.Invalid("overload는 한계에서 도착률을 계산하므로 --load-model을 쓸 수 없다");
        }
        if (options.contains(RunConfig.INFLIGHT_OPTION)) {
            throw new RunConfig.Invalid("overload는 동시 요청 수를 스스로 정하므로 " + RunConfig.INFLIGHT_OPTION + "을 쓸 수 없다");
        }
        requireLimitTogether(config.saturation > 0, options.contains(RunConfig.REQUEST_LIMIT));
        requirePhaseLength(config.measure);
        return new Overload(config, fraction, out).run().exitCode();
    }

    private static double overloadFraction(final List<String> options) throws RunConfig.Invalid {
        final int index = options.indexOf(OVERLOAD_RATE);
        final String raw;
        if (index < 0) {
            raw = "110%";
        } else if (index + 1 < options.size()) {
            options.remove(index);
            raw = options.remove(index);
        } else {
            throw new RunConfig.Invalid(OVERLOAD_RATE + " 값이 없다");
        }
        final double fraction = raw.matches("\\d+(\\.\\d+)?%") ? Double.parseDouble(raw.replace("%", "")) / 100 : 0;
        if (fraction <= FULL_RATE) {
            throw new RunConfig.Invalid(OVERLOAD_RATE + "는 100%를 넘는 비율이어야 한다(예: 110%): " + raw);
        }
        return fraction;
    }

    private static void requireLimitTogether(final boolean saturation, final boolean requestLimit)
            throws RunConfig.Invalid {
        if (saturation && !requestLimit) {
            throw new RunConfig.Invalid(
                    "--saturation을 주면 한계 탐색을 건너뛰므로 연결당 요청 한도 " + RunConfig.REQUEST_LIMIT + "도 필요하다");
        }
        if (requestLimit && !saturation) {
            throw new RunConfig.Invalid(
                    RunConfig.REQUEST_LIMIT + "은 overload에서 --saturation과 함께 쓴다. 없으면 탐색에서 고른 동시 요청 수의 2배를 쓴다");
        }
    }

    private static void requirePhaseLength(final Duration length) throws RunConfig.Invalid {
        if (length.toMillisPart() != 0 || length.toSeconds() < PHASE_SECONDS) {
            throw new RunConfig.Invalid("overload의 --measure는 " + PHASE_SECONDS + "초 이상이고 초 단위여야 한다(회복을 1초 창 "
                    + PHASE_SECONDS + "개로 판정한다): " + length.toMillis() + "ms");
        }
    }
}
