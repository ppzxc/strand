package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.buffer.ByteBuf;
import java.time.Duration;

@SuppressWarnings("PMD.LoosePackageCoupling")
class EnginePart1 extends EngineState {
    EnginePart1(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    long deadlineAfter(final Duration duration) {
        long nanos;
        try {
            nanos = duration.toNanos();
        } catch (ArithmeticException e) {
            nanos = Long.MAX_VALUE;
        }
        return Saturating.add(connectionParams.nanoTime(), nanos);
    }

    ResourceUsage usage(final Resource resource) {
        return connectionParams.budgets().usage(resource);
    }

    void onRead(final ByteBuf buffer) {
        final ConnectionEngine.EngineLoop current = active;
        if (current == null || stopped.get()) {
            return;
        }
        final byte[] bytes = new byte[buffer.readableBytes()];
        buffer.readBytes(bytes);
        current.accept(bytes);
    }

    void requireServer(final String operation) {
        if (connectionParams.role() != ConnectionParams.Role.SERVER) {
            throw new IllegalStateException(operation + "은 서버 연결에서만 부를 수 있다");
        }
    }

    void confirmAttempt() {
        connectionParams.confirmAttempt();
    }

    void releasePreparingSlot() {
        preparation.releaseSlot(() -> connectionParams.budgets().releaseOwner(Resource.PREPARING_CONNECTIONS, 1));
    }

    void completeReleased() {
        if (releasedNotified) {
            return;
        }
        releasedNotified = connectionParams.completeReleased();
    }

    boolean attemptEnded() {
        return connectFailure != null || tornDown.get();
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void notifyReady(final ConnectionEngine.EngineLoop loop) {
        try {
            connectionParams.executeApplication(() -> connectionParams.notifyReady(facade));
        } catch (RuntimeException | Error e) {
            if (connectionParams.role() == ConnectionParams.Role.CLIENT) {
                loop.abandon();
                connectionParams.notifyRejected(new PreparationFailure(connectionParams.peerAddress(), stage, e));
            }
        }
    }
}
