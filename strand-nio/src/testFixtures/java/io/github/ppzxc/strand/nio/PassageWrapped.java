package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Shared NIO test fixtures expose the internal passage wrapper to tests in consumer modules.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
public final class PassageWrapped {
    private PassageWrapped() {}

    public static NioStrandServer.Builder server(
            final NioStrandServer.Builder builder, final PassageWrapping.Wrapper wrapper) {
        return builder.passageWrapper(wrapper);
    }

    public static NioStrandClient.Builder client(
            final NioStrandClient.Builder builder, final PassageWrapping.Wrapper wrapper) {
        return builder.passageWrapper(wrapper);
    }
}
