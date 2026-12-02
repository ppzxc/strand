package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.netty.channel.EventLoopGroup;
import java.util.Objects;
import java.util.concurrent.Executor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Public transport builders inherit these fluent methods from this package-private type.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class GroupSettings<B extends GroupSettings<B>> {
    @Nullable
    EventLoopGroup eventLoops;

    @Nullable
    Executor executorValue;

    @Nullable
    ResourceLimits limits;

    @Nullable
    NettySecurity securityValue;

    long queueLimit;

    long maxFrameSizeValue;

    GroupSettings() {
        queueLimit = WriteQueueLimit.DEFAULT_LIMIT;
        maxFrameSizeValue = EndpointConfig.DEFAULT_FRAME_SIZE;
    }

    abstract B self();

    @CanIgnoreReturnValue
    public B eventLoopGroup(final EventLoopGroup value) {
        eventLoops = Objects.requireNonNull(value, "eventLoopGroup");
        return self();
    }

    @CanIgnoreReturnValue
    public B executor(final Executor value) {
        executorValue = Objects.requireNonNull(value, "executor");
        return self();
    }

    @CanIgnoreReturnValue
    public B resourceLimits(final ResourceLimits value) {
        limits = Objects.requireNonNull(value, "resourceLimits");
        return self();
    }

    @CanIgnoreReturnValue
    public B security(final NettySecurity value) {
        securityValue = Objects.requireNonNull(value, "security");
        return self();
    }

    @CanIgnoreReturnValue
    public B writeQueueBytes(final long value) {
        queueLimit = value;
        return self();
    }

    @CanIgnoreReturnValue
    public B maxFrameSize(final long value) {
        maxFrameSizeValue = value;
        return self();
    }
}
