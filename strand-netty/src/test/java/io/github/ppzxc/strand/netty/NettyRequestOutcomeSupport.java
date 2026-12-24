package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

final class NettyRequestOutcomeSupport {

    static final Duration DEADLINE = Duration.ofMillis(10);

    static final byte[] BODY = new byte[200];

    private NettyRequestOutcomeSupport() {}

    static RequestHandle send(final NettyRig rig, final Duration deadline) {
        return rig.local().request(Request.of(NettyRig.TYPE, BODY), RequestOptions.deadlineAfter(deadline));
    }

    static RequestHandle send(final NettyRig rig) {
        return rig.local().request(Request.of(NettyRig.TYPE, BODY));
    }

    static RequestResult assertOutcome(final RequestHandle handle, final int status, final Certainty certainty)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRigSupport.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.certainty()).isEqualTo(certainty);
        return result;
    }

    static long awaitPeerStream(final NettyRig rig, final int count)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRigSupport.awaitTrue(() -> rig.peer().requestStreams().size() >= count);
        return rig.peer().requestStreams().get(count - 1);
    }

    static long frameBytes() {
        return 20L + BODY.length;
    }

    static void releaseWrites(final NettyRig rig) {
        rig.channel().setCapacity(Long.MAX_VALUE);
    }

    static void endConnection(final NettyRig rig) throws InterruptedException, ExecutionException, TimeoutException {
        rig.peer().hangsUp();
        rig.local().closeNotice();
    }

    static RequestHandle sendWithWriteLimit(final NettyRig rig, final long bytes, final @Nullable Duration deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long writtenBefore = rig.channel().writtenBytes();
        final long stallsBefore = rig.channel().stallCount();
        rig.channel().setCapacity(bytes);
        final RequestHandle handle = deadline == null ? send(rig) : send(rig, deadline);
        NettyRigSupport.awaitTrue(() -> rig.channel().stallCount() > stallsBefore);
        assertThat(rig.channel().writtenBytes() - writtenBefore).isEqualTo(Math.min(bytes, frameBytes()));
        return handle;
    }
}
