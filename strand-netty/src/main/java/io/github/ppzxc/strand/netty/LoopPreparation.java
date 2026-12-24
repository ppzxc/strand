package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class LoopPreparation {
    private final EngineState state;
    private final ConnectionParams params;
    private final ConnectionPreparation preparing;
    private final LoopClosing closing;
    private final Endpoint endpoint;
    private final Inbound inbound;
    private final @Nullable TlsPipe tls;

    LoopPreparation(
            final EngineState state,
            final ConnectionParams params,
            final ConnectionPreparation preparing,
            final LoopClosing closing,
            final Endpoint endpoint,
            final Inbound inbound,
            final @Nullable TlsPipe tls) {
        this.state = state;
        this.params = params;
        this.preparing = preparing;
        this.closing = closing;
        this.endpoint = endpoint;
        this.inbound = inbound;
        this.tls = tls;
    }

    void cancel() {
        if (state.isPreparing()) {
            final ConnectionAttemptCancelledException cancelled = new ConnectionAttemptCancelledException();
            closing.setEndCause(cancelled);
            preparing.failPreparation(state.getStage(), cancelled);
            endpoint.disconnect();
        }
    }

    void check() {
        if (!state.isPreparing()) {
            return;
        }
        if (state.isAtStage(PreparationStage.SECURITY)
                && Objects.requireNonNull(tls).handshakeComplete()) {
            state.setStage(inbound.stageAfterSecurity());
        }
        if (state.isAtStage(PreparationStage.UPGRADE) && inbound.upgraded()) {
            state.setStage(PreparationStage.HELLO);
        }
        if (params.nanoTime() - params.prepareByNanos >= 0) {
            final PreparationDeadlineExceededException deadline = new PreparationDeadlineExceededException();
            closing.setEndCause(deadline);
            preparing.failPreparation(state.getStage(), deadline);
            endpoint.disconnect();
        }
    }
}
