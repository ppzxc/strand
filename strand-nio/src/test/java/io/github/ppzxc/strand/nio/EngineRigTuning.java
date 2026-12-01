package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.Passage;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test helper wraps NIO internal transport/configuration types for deterministic engine tests.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class EngineRigTuning {
    UnaryOperator<EndpointConfig> configTransform = c -> c;
    UnaryOperator<Passage> passageWrapper = p -> p;
    UnaryOperator<EndpointConfig> peerConfigMapper = c -> c;
    long closeFinishNanos = TimeUnit.SECONDS.toNanos(5);
    long writeQueueLimit = 64L << 20;
    long connLimit = 8;

    @CanIgnoreReturnValue
    EngineRigTuning perConnection(final long value) {
        this.connLimit = value;
        return this;
    }

    @CanIgnoreReturnValue
    EngineRigTuning config(final UnaryOperator<EndpointConfig> value) {
        this.configTransform = value;
        return this;
    }

    @CanIgnoreReturnValue
    EngineRigTuning passage(final UnaryOperator<Passage> value) {
        this.passageWrapper = value;
        return this;
    }

    @CanIgnoreReturnValue
    EngineRigTuning peerConfig(final UnaryOperator<EndpointConfig> value) {
        this.peerConfigMapper = value;
        return this;
    }

    Passage wrapPassage(final Passage passage) {
        return passageWrapper.apply(passage);
    }

    EndpointConfig transformConfig(final EndpointConfig config) {
        return configTransform.apply(config);
    }

    EndpointConfig transformPeerConfig(final EndpointConfig config) {
        return peerConfigMapper.apply(config);
    }

    @CanIgnoreReturnValue
    EngineRigTuning closeFinish(final Duration value) {
        this.closeFinishNanos = value.toNanos();
        return this;
    }

    @CanIgnoreReturnValue
    EngineRigTuning writeQueueBytes(final long value) {
        this.writeQueueLimit = value;
        return this;
    }
}
