package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.NioInternalViolationSample;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This sample intentionally depends on nio.internal to prove the architecture rule.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public final class NettyTransportViolationSample {
    public NettyTransportViolationSample(final NioInternalViolationSample dependency) {
        Objects.requireNonNull(dependency);
    }
}
