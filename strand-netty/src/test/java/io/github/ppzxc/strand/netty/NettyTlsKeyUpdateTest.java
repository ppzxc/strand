package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.netty.buffer.ByteBuf;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NettyTlsKeyUpdateTest {
    private static final int TWO_TLS_RECORDS = 32 * 1024;

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15})
    void aResponseBehindKeyUpdatesArrivesWheneverTheSocketTakesOutputAgain(final int refusals)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice = noticeAfterResponse(refusals, wire -> {
            wire.requestNewKeys();
            wire.requestNewKeys();
            wire.endTls();
        });

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15})
    void aTlsCloseBehindKeyUpdatesEndsTheConnectionWheneverTheSocketTakesOutputAgain(final int refusals)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CloseNotice notice = noticeAfterResponse(refusals, wire -> {
            wire.writeRaw(new byte[0]);
            wire.requestNewKeys();
            wire.requestNewKeys();
            wire.endTls();
        });

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    private CloseNotice noticeAfterResponse(final int refusals, final LastWordsPeer.Ending ending)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.tls());
        final LastWordsPeer peer = closeables.track(new LastWordsPeer(true, 0, ending));
        final HeldChannel channel = new HeldChannel(refusals);
        final NettyStrandClient client = fixture.clientBuilder()
                .channels(() -> channel)
                .idlePingInterval(Duration.ofMinutes(1))
                .ackTimeout(Duration.ofSeconds(30))
                .build();
        final NettyStrandConnection connection =
                AppFixture.get(client.connect(peer.address(), Transport.webSocket("/s")));
        closeables.track(connection::abort);
        final RequestHandle handle = connection.request(Request.of(AppFixture.TYPE, new byte[1]));
        peer.awaitRequest();
        channel.hold();
        connection.request(Request.of(AppFixture.TYPE, new byte[TWO_TLS_RECORDS]));
        channel.releaseAfterNextRead();
        peer.speak();

        assertThat(fixture.result(handle.result()).status()).isEqualTo(Status.OK);
        return fixture.result(connection.closed());
    }

    private static final class HeldChannel extends StrandChannel {
        private final CountDownLatch refused = new CountDownLatch(1);
        private final AtomicBoolean held = new AtomicBoolean();
        private final AtomicBoolean releasing = new AtomicBoolean();
        private final AtomicBoolean spoken = new AtomicBoolean();
        private final AtomicInteger refusals;

        HeldChannel(final int refusals) {
            super();
            this.refusals = new AtomicInteger(refusals);
        }

        void hold() {
            held.set(true);
        }

        void releaseAfterNextRead() {
            AppSupport.await(refused);
            releasing.set(true);
        }

        @Override
        protected int doReadBytes(final ByteBuf buffer) throws Exception {
            final int count = super.doReadBytes(buffer);
            if (releasing.get() && count > 0) {
                spoken.set(true);
            }
            return count;
        }

        @Override
        public int writeAttempt(final ByteBuffer bytes) throws IOException {
            if (spoken.get() && refusals.getAndDecrement() == 0) {
                held.set(false);
            }
            final int written;
            if (held.get()) {
                refused.countDown();
                written = 0;
            } else {
                written = super.writeAttempt(bytes);
            }
            return written;
        }
    }
}
