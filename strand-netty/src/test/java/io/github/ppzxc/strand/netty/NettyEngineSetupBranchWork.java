package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class NettyEngineSetupBranchWork {
    private NettyEngineSetupBranchWork() {
        throw new UnsupportedOperationException();
    }

    static Throwable failureOf(final NettyRig rig) {
        final NettyRigSetup setup = rig.setup();
        final CompletableFuture<NettyStrandConnection> ready = setup.readiness();
        assertThatThrownBy(() -> ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
        try {
            ready.get();
            throw new AssertionError("준비가 실패해야 한다");
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
