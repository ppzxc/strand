package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.TlsSizes;
import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
public final class NettyMinimumProgress {
    private NettyMinimumProgress() {}

    @SuppressWarnings("PMD.ShortMethodName")
    public static MinimumProgressSpace of(
            final NettySecurity security,
            final long maxFrameSize,
            final long outgoingRequests,
            final long incomingRequests) {
        Objects.requireNonNull(security, "security");
        final SSLContext context = security.tlsContext();
        final ProgressSpace space = ProgressSpace.derive(
                outgoingRequests, incomingRequests, maxFrameSize, context == null ? null : TlsSizes.of(context));
        return space.toApi();
    }
}
