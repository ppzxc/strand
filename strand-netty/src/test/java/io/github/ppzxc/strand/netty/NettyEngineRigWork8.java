package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyEngineRigWork8 extends NettyEngineRigWork7 {
    NettyEngineRigWork8(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super(role, handler, tuning);
    }

    void tick(final long milliseconds) throws InterruptedException, ExecutionException, TimeoutException {
        clock.addAndGet(Duration.ofMillis(milliseconds).toNanos());
        step();
    }
}
