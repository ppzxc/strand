package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Describes why a connection attempt failed during preparation.
@NullMarked
public final class PreparationFailure {
    private final SocketAddress peerAddress;
    private final PreparationStage failureStage;
    private final Throwable rootCause;

    PreparationFailure(final SocketAddress remoteAddress, final PreparationStage stage, final Throwable cause) {
        this.peerAddress = Objects.requireNonNull(remoteAddress);
        this.failureStage = Objects.requireNonNull(stage);
        this.rootCause = Objects.requireNonNull(cause);
    }

    /// Returns the remote address used by the failed attempt.
    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    /// Returns the preparation stage that failed.
    public PreparationStage stage() {
        return failureStage;
    }

    /// Returns the original throwable that caused the preparation failure.
    @SuppressWarnings("EI_EXPOSE_REP")
    @PolicyException(
            rule = "EI_EXPOSE_REP",
            reason = "The public API preserves the original cause's type, chain, and identity.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public Throwable cause() {
        return rootCause;
    }

    /// Returns a concise description without including failure details.
    @Override
    public String toString() {
        return "PreparationFailure[remoteAddress=" + peerAddress + ", stage=" + failureStage + ", cause="
                + rootCause.getClass().getName() + "]";
    }
}
