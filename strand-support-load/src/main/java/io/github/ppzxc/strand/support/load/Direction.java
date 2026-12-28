package io.github.ppzxc.strand.support.load;

import java.util.Objects;

enum Direction {
    INBOUND("in"),
    OUTBOUND("out"),
    BOTH("both");

    private static final int SMALL_BODY = 64;

    private final String text;

    Direction(final String label) {
        this.text = label;
    }

    static Direction parse(final String raw) throws RunConfig.Invalid {
        for (final Direction direction : values()) {
            if (Objects.equals(direction.text, raw)) {
                return direction;
            }
        }
        throw new RunConfig.Invalid("--directions 값 '" + raw + "'을(를) 지원하지 않는다. 지원: in, out, both");
    }

    String label() {
        return text;
    }

    Bodies bodies(final int size) {
        return switch (this) {
            case INBOUND -> new Bodies(size, SMALL_BODY);
            case OUTBOUND -> new Bodies(SMALL_BODY, size);
            case BOTH -> Bodies.same(size);
        };
    }
}
