package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.TlsSizes;
import java.util.Objects;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;

/** Defines the minimum resource space needed for NIO progress. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@NullMarked
public final class NioMinimumProgress {
    private NioMinimumProgress() {}

    /** Derives the minimum progress capacity for the configured frame and
     * request limits. */
    @SuppressWarnings("PMD.ShortMethodName")
    public static MinimumProgressSpace of(
            final NioSecurity security,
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
