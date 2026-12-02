package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.RequestHandle;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyRequestOutcomeWork3 extends NettyRequestOutcomeWork2 {
    RequestHandle sendWithWriteLimit(final long bytes, final @Nullable Duration deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long writtenBefore = rig.written();
        final long stallsBefore = rig.stalls();
        rig.writeCapacity(bytes);
        final RequestHandle handle = deadline == null ? send() : send(deadline);
        NettyRig.awaitTrue(() -> rig.stalls() > stallsBefore);
        assertThat(rig.written() - writtenBefore).isEqualTo(Math.min(bytes, frameBytes()));
        return handle;
    }
}
