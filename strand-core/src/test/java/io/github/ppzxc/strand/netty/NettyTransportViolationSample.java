package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.nio.internal.NioInternalViolationSample;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
public final class NettyTransportViolationSample {
    public NettyTransportViolationSample(final NioInternalViolationSample dependency) {
        Objects.requireNonNull(dependency);
    }
}
