package io.github.ppzxc.strand.nio;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.net.SocketAddress;
import java.util.Objects;

public final class PreparationFailure {
    private final SocketAddress peerAddress;
    private final PreparationStage stageValue;
    private final Throwable causeValue;

    PreparationFailure(final SocketAddress remoteAddress, final PreparationStage stage, final Throwable cause) {
        this.peerAddress = Objects.requireNonNull(remoteAddress);
        this.stageValue = Objects.requireNonNull(stage);
        this.causeValue = Objects.requireNonNull(cause);
    }

    public SocketAddress remoteAddress() {
        return peerAddress;
    }

    public PreparationStage stage() {
        return stageValue;
    }

    @SuppressFBWarnings(
            value = "EI_EXPOSE_REP",
            justification = "The public API preserves the original throwable instance and subtype for callers.")
    public Throwable cause() {
        return causeValue;
    }

    @Override
    public String toString() {
        return "PreparationFailure[remoteAddress=" + peerAddress + ", stage=" + stageValue + ", cause="
                + causeValue.getClass().getName() + "]";
    }
}
