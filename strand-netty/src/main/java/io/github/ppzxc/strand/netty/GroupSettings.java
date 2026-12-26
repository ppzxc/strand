package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.netty.channel.EventLoopGroup;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.PublicMemberInNonPublicType")
abstract class GroupSettings<B extends GroupSettings<B>> {
    @Nullable
    EventLoopGroup eventLoops;

    @Nullable
    Executor executorValue;

    @Nullable
    ResourceLimits limits;

    @Nullable
    NettySecurity securityValue;

    @Nullable
    BiConsumer<IncomingRequest, Throwable> handlerFailure;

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
    public B onHandlerFailure(final BiConsumer<IncomingRequest, Throwable> value) {
        handlerFailure = Objects.requireNonNull(value, "onHandlerFailure");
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
