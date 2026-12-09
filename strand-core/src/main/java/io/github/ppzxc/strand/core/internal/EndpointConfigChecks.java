package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

@NullMarked
public abstract class EndpointConfigChecks {

    EndpointConfigChecks() {
        super();
    }

    abstract boolean isSettingsType();

    public static EndpointConfig defaults() {
        return new EndpointConfig();
    }

    public static void validateMaxFrameSize(final long value) {
        if (value < EndpointConfig.MIN_FRAME_SIZE || value > HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT) {
            throw new IllegalArgumentException("maxFrameSize는 " + EndpointConfig.MIN_FRAME_SIZE + " 이상 "
                    + HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT + " 이하여야 한다: " + value);
        }
    }
}
