package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.netty.internal.NettyInternalViolationSample;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
public final class NioTransportViolationSample {
    public NioTransportViolationSample(final NettyInternalViolationSample dependency) {
        Objects.requireNonNull(dependency);
    }
}
