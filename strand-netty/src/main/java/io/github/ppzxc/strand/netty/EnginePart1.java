package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.buffer.ByteBuf;
import java.time.Duration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This slice crosses into netty.internal ConnectionBudgets, ProgressSpace, StrandChannel.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class EnginePart1 extends EngineState {
    EnginePart1(final NettyStrandConnection facade, final ConnectionParams params, final StrandChannel channel) {
        super(facade, params, channel);
    }

    void returnIncomingBytes(final IncomingState state) {
        if (state.claimBytesReturn()) {
            connectionParams.budgets().release(Resource.INCOMING_BYTES, state.reservedBytes);
        }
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

    static void releaseAdmission(final ConnectionBudgets budgets, final @Nullable Resource denied) {
        if (denied != null) {
            budgets.releaseOwner(Resource.TOTAL_CONNECTIONS, 1);
            budgets.releaseOwner(Resource.PREPARING_CONNECTIONS, 1);
        }
    }

    static long[] progressAmounts(final ProgressSpace space) {
        return new long[] {
            space.frameAssembly(),
            space.controlOutput(),
            space.resultEvent(),
            space.tlsPlaintext(),
            space.tlsCiphertext(),
            space.tlsControl()
        };
    }
}
