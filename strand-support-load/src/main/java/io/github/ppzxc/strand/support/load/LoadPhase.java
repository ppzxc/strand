package io.github.ppzxc.strand.support.load;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

record LoadPhase(String name, double ratePerSecond, Duration duration) {
    static final String MEASURE = "measure";
    private static final String PHASES = "--phases";
    private static final int FIELDS = 3;

    static List<LoadPhase> parse(final String raw) throws RunConfig.Invalid {
        final List<LoadPhase> phases = new ArrayList<>();
        for (final String part : raw.split(",", -1)) {
            final String[] fields = part.split(":", -1);
            if (fields.length != FIELDS) {
                throw new RunConfig.Invalid(PHASES + " 형식이 아니다(이름:요청/초:밀리초): " + part);
            }
            try {
                phases.add(timed(fields, part));
            } catch (NumberFormatException e) {
                throw new RunConfig.Invalid(PHASES + " 형식이 아니다(이름:요청/초:밀리초): " + part, e);
            }
        }
        return phases;
    }

    private static LoadPhase timed(final String[] fields, final String part) throws RunConfig.Invalid {
        final double rate = Double.parseDouble(fields[1]);
        final Duration length = Duration.ofMillis(Long.parseLong(fields[2]));
        if (Double.isFinite(rate) && rate > 0 && length.isPositive()) {
            return new LoadPhase(fields[0], rate, length);
        }
        throw new RunConfig.Invalid(PHASES + "의 도착률과 길이는 양수여야 한다: " + part);
    }

    static String format(final List<LoadPhase> phases, final double fraction) {
        return phases.stream()
                .map(phase -> phase.name + ":" + phase.ratePerSecond * fraction + ":" + phase.duration.toMillis())
                .collect(Collectors.joining(","));
    }

    long seconds() {
        return duration.toSeconds();
    }

    long nanos() {
        return duration.toNanos();
    }
}
