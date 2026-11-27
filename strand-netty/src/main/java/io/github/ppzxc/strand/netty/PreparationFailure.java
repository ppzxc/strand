package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.net.SocketAddress;
import java.util.Objects;

public final class PreparationFailure {
    private final SocketAddress remoteAddress;
    private final PreparationStage stage;
    private final Throwable cause;

    PreparationFailure(SocketAddress remoteAddress, PreparationStage stage, Throwable cause) {
        this.remoteAddress = Objects.requireNonNull(remoteAddress);
        this.stage = Objects.requireNonNull(stage);
        this.cause = Objects.requireNonNull(cause);
    }

    public SocketAddress remoteAddress() {
        return remoteAddress;
    }

    public PreparationStage stage() {
        return stage;
    }

    @SuppressFBWarnings(
            value = "EI_EXPOSE_REP",
            justification =
                    "The cause accessor preserves the original Throwable type, cause chain, and identity as part of the API contract.")
    @PolicyException(
            rule = "EI_EXPOSE_REP",
            reason =
                    "The cause accessor preserves the original Throwable type, cause chain, and identity as part of the API contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public Throwable cause() {
        return cause;
    }

    @Override
    public String toString() {
        return "PreparationFailure[remoteAddress=" + remoteAddress + ", stage=" + stage + ", cause="
                + cause.getClass().getName() + "]";
    }
}
