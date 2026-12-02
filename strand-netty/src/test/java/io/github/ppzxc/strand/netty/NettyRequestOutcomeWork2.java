package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyRequestOutcomeWork2 extends NettyRequestOutcomeWork {
    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    RequestHandle send(final Duration deadline) {
        return rig.request(Request.of(NettyRig.TYPE, BODY), RequestOptions.deadlineAfter(deadline));
    }

    RequestHandle send() {
        return rig.request(Request.of(NettyRig.TYPE, BODY));
    }

    static RequestResult assertOutcome(final RequestHandle handle, final int status, final Certainty certainty)
            throws InterruptedException, ExecutionException, TimeoutException {
        NettyRig.awaitTrue(() -> handle.result().isDone());
        final RequestResult result = handle.result().resultNow();
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.certainty()).isEqualTo(certainty);
        return result;
    }

    long awaitPeerStream(final int count) throws InterruptedException, ExecutionException, TimeoutException {
        NettyRig.awaitTrue(() -> rig.peerRequestStreams().size() >= count);
        return rig.peerRequestStreams().get(count - 1);
    }

    static long frameBytes() {
        return 20L + BODY.length;
    }

    void releaseWrites() {
        rig.writeCapacity(Long.MAX_VALUE);
    }

    void endConnection() throws InterruptedException, ExecutionException, TimeoutException {
        rig.peerHangsUp();
        rig.closeNotice();
    }
}
