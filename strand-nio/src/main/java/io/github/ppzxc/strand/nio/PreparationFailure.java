package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.net.SocketAddress;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/** Describes why a connection attempt failed during preparation. */
@NullMarked
public final class PreparationFailure {
    private final SocketAddress peerAddress;
    private final PreparationStage stageValue;
    private final Throwable causeValue;

    PreparationFailure(final SocketAddress remoteAddress, final PreparationStage stage, final Throwable cause) {
        this.peerAddress = Objects.requireNonNull(remoteAddress);
        this.stageValue = Objects.requireNonNull(stage);
        this.causeValue = Objects.requireNonNull(cause);
    }

    /** Returns the remote address used by the failed attempt. */
    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    /** Returns the preparation stage that failed. */
    public PreparationStage stage() {
        return stageValue;
    }

    /** Returns the original throwable that caused the preparation failure. */
    @SuppressWarnings("EI_EXPOSE_REP")
    @PolicyException(
            rule = "EI_EXPOSE_REP",
            reason = "The public API preserves the original cause's type, chain, and identity.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public Throwable cause() {
        return causeValue;
    }

    /** Returns a concise description without including failure details. */
    @Override
    public String toString() {
        return "PreparationFailure[remoteAddress=" + peerAddress + ", stage=" + stageValue + ", cause="
                + causeValue.getClass().getName() + "]";
    }
}
