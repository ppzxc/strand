package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.Passage;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@SuppressWarnings({"PMD.LoosePackageCoupling"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class EngineConnectionEndFixture {
    static final byte[] BODY = new byte[20];
    static final long FINISH_MS = 100;

    final FaultyPassage faulty = new FaultyPassage();

    @Nullable
    EngineRig rig;

    static final class FaultyPassage implements Passage {
        private Passage inner;
        final AtomicBoolean failsAfterClose = new AtomicBoolean();
        private final AtomicBoolean shutdownDone = new AtomicBoolean();
        final IOException readFailure = new IOException("읽기 실패");
        final AtomicBoolean readsFail = new AtomicBoolean();

        Passage around(final Passage passage) {
            this.inner = passage;
            return this;
        }

        void failReads() {
            readsFail.set(true);
        }

        void failAfterClose() {
            failsAfterClose.set(true);
        }

        @Override
        public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
                throws IOException {
            if (readsFail.get() || (failsAfterClose.get() && shutdownDone.get())) {
                throw readFailure;
            }
            return inner.await(timeoutMs, waitForRead, waitForWrite);
        }

        @Override
        public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
            return inner.writeBytes(bytes, offset, length);
        }

        @Override
        public boolean pendingOutput() {
            return inner.pendingOutput();
        }

        @Override
        public void wakeup() {
            inner.wakeup();
        }

        @Override
        public void shutdownOutput() {
            shutdownDone.set(true);
            inner.shutdownOutput();
        }

        @Override
        public void close() {
            inner.close();
        }
    }

    @AfterEach
    void tearDown() {
        if (rig != null) {
            rig.close();
        }
    }

    EngineRigTuning tuning() {
        return new EngineRigTuning().passage(faulty::around).closeFinish(Duration.ofMillis(FINISH_MS));
    }

    RequestHandle send() {
        return rig.controls().connectionControl().request(Request.of(EngineRig.TYPE, BODY));
    }

    CloseNotice notice() throws InterruptedException, ExecutionException, TimeoutException {
        return rig.controls().connectionControl().closeNotice();
    }

    CloseNotice noticeAfterAdvancing() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!rig.controls().connectionControl().isClosed() && System.nanoTime() < limit) {
            rig.controls().clockControl().advance(Duration.ofMillis(FINISH_MS + 5));
            TimeUnit.MILLISECONDS.sleep(5);
        }
        return notice();
    }

    static void expectOutcome(final RequestHandle handle, final int status, final Certainty certainty) {
        assertThat(handle.result().isDone()).isTrue();
        assertThat(handle.result().resultNow().status()).isEqualTo(status);
        assertThat(handle.result().resultNow().certainty()).isEqualTo(certainty);
    }

    void expectCloseSender(final CloseNotice notice, final CloseNotice.Sender sender) {
        assertThat(notice.sender()).contains(sender);
        assertThat(rig.controls().peerWire().eventKinds()).contains(Event.Kind.CLOSED);
    }
}
