package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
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
