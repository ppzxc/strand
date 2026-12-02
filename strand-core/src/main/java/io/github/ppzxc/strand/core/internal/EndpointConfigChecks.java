package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Static checks and the default endpoint configuration. */
@NullMarked
public abstract class EndpointConfigChecks {

    EndpointConfigChecks() {
        super();
    }

    abstract boolean isSettingsType();

    public static EndpointConfig defaults() {
        return new EndpointConfig();
    }

    /// Validates that a maximum frame size is within the protocol limits.
    public static void validateMaxFrameSize(final long value) {
        if (value < EndpointConfig.MIN_FRAME_SIZE || value > HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT) {
            throw new IllegalArgumentException("maxFrameSize는 " + EndpointConfig.MIN_FRAME_SIZE + " 이상 "
                    + HelloParams.MAX_FRAME_SIZE_UPPER_LIMIT + " 이하여야 한다: " + value);
        }
    }
}
