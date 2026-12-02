package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.PublicMemberInNonPublicType"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO facade code intentionally depends on its private internal implementation package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Public fluent methods must be inherited from this package-private base by public builder types.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
abstract class CommonChannelSettings<B extends CommonChannelSettings<B>> {
    @Nullable
    NioSecurity securityValue;

    long maxFrameSizeValue;
    Duration pingInterval;
    Duration ackTimeoutValue;
    LongSupplier nanoClockSource;
    PassageWrapping.@Nullable Wrapper wrapper;

    CommonChannelSettings() {
        maxFrameSizeValue = EndpointConfig.DEFAULT_FRAME_SIZE;
        pingInterval = Duration.ofMillis(EndpointConfig.DEFAULT_IDLE_MS);
        ackTimeoutValue = Duration.ofMillis(EndpointConfig.DEFAULT_ACK_MS);
        nanoClockSource = System::nanoTime;
    }

    abstract B self();

    @CanIgnoreReturnValue
    public B security(final NioSecurity value) {
        this.securityValue = Objects.requireNonNull(value, "security");
        return self();
    }

    @CanIgnoreReturnValue
    public B maxFrameSize(final long value) {
        this.maxFrameSizeValue = value;
        return self();
    }

    @CanIgnoreReturnValue
    public B idlePingInterval(final Duration value) {
        this.pingInterval = Objects.requireNonNull(value, "idlePingInterval");
        return self();
    }

    @CanIgnoreReturnValue
    public B ackTimeout(final Duration value) {
        this.ackTimeoutValue = Objects.requireNonNull(value, "ackTimeout");
        return self();
    }

    @CanIgnoreReturnValue
    B passageWrapper(final PassageWrapping.Wrapper value) {
        this.wrapper = Objects.requireNonNull(value);
        return self();
    }

    @CanIgnoreReturnValue
    B nanoClock(final LongSupplier value) {
        this.nanoClockSource = Objects.requireNonNull(value);
        return self();
    }
}
