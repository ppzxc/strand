package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Describes why a connection attempt failed during preparation.
@NullMarked
public final class PreparationFailure {
    private final SocketAddress remoteAddress;
    private final PreparationStage stage;
    private final Throwable cause;

    PreparationFailure(final SocketAddress remoteAddress, final PreparationStage stage, final Throwable cause) {
        this.remoteAddress = Objects.requireNonNull(remoteAddress);
        this.stage = Objects.requireNonNull(stage);
        this.cause = Objects.requireNonNull(cause);
    }

    /// Returns the remote address used by the failed attempt.
    public SocketAddress remoteAddress() {
        return remoteAddress;
    }

    /// Returns the preparation stage that failed.
    public PreparationStage stage() {
        return stage;
    }

    /// Returns the original throwable that caused the preparation failure.
    @SuppressWarnings("EI_EXPOSE_REP")
    @PolicyException(
            rule = "EI_EXPOSE_REP",
            reason = "The public API preserves the original cause's type, chain, and identity.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public Throwable cause() {
        return cause;
    }

    /// Returns a concise description without including failure details.
    @Override
    public String toString() {
        return "PreparationFailure[remoteAddress=" + remoteAddress + ", stage=" + stage + ", cause="
                + cause.getClass().getName() + "]";
    }
}
