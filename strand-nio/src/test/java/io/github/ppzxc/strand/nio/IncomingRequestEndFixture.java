package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.AcceptanceKind;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class IncomingRequestEndFixture {
    static final long WAIT_MS = TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS);

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    @Nullable
    EngineRig rig;

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    IncomingRequest takeReceived() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final IncomingRequest request = received.poll(WAIT_MS, TimeUnit.MILLISECONDS);
        assertThat(request).as("핸들러가 요청을 받았다").isNotNull();
        return request;
    }

    static void awaitEnded(final IncomingRequest request)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (!request.ended().isDone() && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(5);
        }
        assertThat(request.ended().isDone()).isTrue();
    }

    void awaitUsedZero(final Resource resource)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (rig.controls().connectionControl().used(resource) != 0 && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(5);
        }
        assertThat(rig.controls().connectionControl().used(resource)).isZero();
    }

    static AcceptanceKind kindOf(final Result<ResponseAcceptance> result)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        while (!result.isDone() && System.nanoTime() < limit) {
            TimeUnit.MILLISECONDS.sleep(5);
        }
        assertThat(result.isDone()).isTrue();
        return result.resultNow().kind();
    }

    void injectReset(final long streamId, final long errorCode) {
        final ByteBuffer frame = ByteBuffer.allocate(24);
        frame.putInt(20).putShort((short) 4).put((byte) 0).put((byte) 0).putLong(streamId);
        frame.putShort((short) 0).putShort((short) 0).putInt((int) errorCode);
        rig.controls().passageControl().writes().inject(frame.array());
        rig.controls().driver().settle();
    }

    void startServerThatDoesNotRespond()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        rig = EngineRigFactory.server(received::add);
    }

    static void inspectConnectionEndWhenDone(
            final SoftAssertions softly, final IncomingRequest request, final boolean ended)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        if (ended) {
            softly.assertThat(request.ended().resultNow().isConnectionEnd()).isTrue();
            softly.assertThat(request.ended().resultNow().errorCode()).isEmpty();
            softly.assertThat(kindOf(request.respond(Status.OK, new byte[0]))).isEqualTo(AcceptanceKind.REQUEST_ENDED);
        }
    }
}
