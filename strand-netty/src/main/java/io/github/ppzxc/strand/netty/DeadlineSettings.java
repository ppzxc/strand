package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Public transport builders inherit these deadline methods from this package-private type.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class DeadlineSettings<B extends DeadlineSettings<B>> extends GroupSettings<B> {
    @Nullable
    Duration prepareDeadline;

    @Nullable
    Duration gracePeriod;

    @Nullable
    Duration shutdownLimit;

    Duration finishLimit;

    Duration pingInterval;

    Duration ackTimeoutValue;

    DeadlineSettings() {
        super();
        finishLimit = Duration.ofSeconds(5);
        pingInterval = Duration.ofMillis(EndpointConfig.DEFAULT_IDLE_MS);
        ackTimeoutValue = Duration.ofMillis(EndpointConfig.DEFAULT_ACK_MS);
    }

    @CanIgnoreReturnValue
    public B preparationDeadline(final Duration value) {
        prepareDeadline = Objects.requireNonNull(value, "preparationDeadline");
        return self();
    }

    @CanIgnoreReturnValue
    public B shutdownGrace(final Duration value) {
        gracePeriod = Objects.requireNonNull(value, "shutdownGrace");
        return self();
    }

    @CanIgnoreReturnValue
    public B shutdownDeadline(final Duration value) {
        shutdownLimit = Objects.requireNonNull(value, "shutdownDeadline");
        return self();
    }

    @CanIgnoreReturnValue
    public B closeFinishDeadline(final Duration value) {
        finishLimit = Objects.requireNonNull(value, "closeFinishDeadline");
        return self();
    }

    @CanIgnoreReturnValue
    public B idlePingInterval(final Duration value) {
        pingInterval = Objects.requireNonNull(value, "idlePingInterval");
        return self();
    }

    @CanIgnoreReturnValue
    public B ackTimeout(final Duration value) {
        ackTimeoutValue = Objects.requireNonNull(value, "ackTimeout");
        return self();
    }
}
