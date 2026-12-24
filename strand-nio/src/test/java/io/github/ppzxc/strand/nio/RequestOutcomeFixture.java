package io.github.ppzxc.strand.nio;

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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@SuppressWarnings("NullAway.Init")
class RequestOutcomeFixture {
    static final Duration DEADLINE = Duration.ofMillis(10);
    static final byte[] BODY = new byte[200];

    EngineRig rig;

    EngineRigPassageWriteControl passage;

    EngineRigGateControl gate;

    EngineRigPeerControl peer;

    @AfterEach
    @SuppressWarnings("RedundantNullCheck")
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    void useRig(final EngineRig value) {
        rig = value;
        passage = value.controls().passageControl().writes();
        gate = value.controls().gateControl();
        peer = value.controls().peerControl();
    }

    RequestHandle send(final Duration deadline) {
        final NioStrandConnection connection = peer.connection();
        return connection.request(Request.of(EngineRig.TYPE, BODY), RequestOptions.deadlineAfter(deadline));
    }

    RequestHandle send() {
        final NioStrandConnection connection = peer.connection();
        return connection.request(Request.of(EngineRig.TYPE, BODY));
    }

    static void assertOutcome(final RequestHandle handle, final int status, final Certainty certainty) {
        assertThat(handle.result().isDone()).isTrue();
        final RequestResult result = handle.result().resultNow();
        assertThat(result.status()).isEqualTo(status);
        assertThat(result.certainty()).isEqualTo(certainty);
    }

    RequestHandle sendWithWriteLimit(final long bytes, final @Nullable Duration deadline) {
        final int before = passage.writtenByteCount();
        passage.writeCapacity(bytes);
        final RequestHandle handle = deadline == null ? send() : send(deadline);
        rig.controls().driver().settle();
        assertThat(passage.writtenByteCount() - before).isEqualTo(Math.min(bytes, frameBytes()));
        return handle;
    }

    static long frameBytes() {
        return 20L + BODY.length;
    }

    void endConnectionFromThePeer() {
        rig.controls().peerWire().hangup();
        rig.controls().driver().settle();
    }

    void endConnection() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig.controls().passageControl().state().close();
        rig.controls().driver().settle();
        final NioStrandConnection connection = peer.connection();
        peer.result(connection.closed());
    }
}
