package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.netty.internal.NettyInternalViolationSample;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This sample intentionally depends on netty.internal to prove the architecture rule.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
public final class NioTransportViolationSample {
    public NioTransportViolationSample(final NettyInternalViolationSample dependency) {
        Objects.requireNonNull(dependency);
    }
}
