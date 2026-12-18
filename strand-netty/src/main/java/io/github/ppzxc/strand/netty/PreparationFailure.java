package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.net.SocketAddress;
import java.util.Objects;

public final class PreparationFailure {
    private final SocketAddress peerAddress;
    private final PreparationStage failureStage;
    private final Throwable rootCause;

    PreparationFailure(final SocketAddress remoteAddress, final PreparationStage stage, final Throwable cause) {
        this.peerAddress = Objects.requireNonNull(remoteAddress);
        this.failureStage = Objects.requireNonNull(stage);
        this.rootCause = Objects.requireNonNull(cause);
    }

    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    public PreparationStage stage() {
        return failureStage;
    }

    @SuppressFBWarnings(
            value = "EI_EXPOSE_REP",
            justification = "The public API preserves the original throwable instance and subtype for callers.")
    public Throwable cause() {
        return rootCause;
    }

    @Override
    public String toString() {
        return "PreparationFailure[remoteAddress=" + peerAddress + ", stage=" + failureStage + ", cause="
                + rootCause.getClass().getName() + "]";
    }
}
