package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.EOFException;
import java.io.IOException;
import java.time.Duration;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineConnectionEndTest {
    private static final byte[] BODY = new byte[20];
    private static final long FINISH_MS = 100;

    private @Nullable NettyEngineRig rig;

    @AfterEach
    void tearDown() throws IOException {
        if (rig != null) {
            rig.close();
        }
    }

    private NettyEngineRig client() throws Exception {
        rig = NettyEngineRig.client(new NettyEngineRig.Tuning().closeFinish(Duration.ofMillis(FINISH_MS)));
        return rig;
    }

    private RequestHandle send() {
        return rig.connection.request(Request.of(NettyEngineRig.TYPE, BODY));
    }

    private CloseNotice notice() throws Exception {
        return rig.fixture.result(rig.connection.closed());
    }

    private RequestHandle sendAndAwaitPeer() throws Exception {
        final RequestHandle handle = send();
        rig.awaitPeerRequests(1);
        return handle;
    }

    private void assertOutcome(final RequestHandle handle, final int status, final Certainty certainty)
            throws Exception {
        assertThat(rig.fixture.result(handle.result()).status()).isEqualTo(status);
        assertThat(handle.result().resultNow().certainty()).isEqualTo(certainty);
    }

    @Test
    void closingTheConnectionLetsPendingStreamsFinishThenBothSidesAreToldItWasAClose() throws Exception {
        client();
        final RequestHandle pending = sendAndAwaitPeer();

        rig.connection.close();
        rig.settleLoop();
        assertThat(pending.result().isDone()).isFalse();

        rig.peerRespond(rig.peerRequestStreams().get(0), 0, new byte[] {7});
        assertOutcome(pending, 0, Certainty.RESPONSE);

        NettyRig.awaitTrue(rig.peer::ended);
        rig.peerHangsUp();
        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        assertThat(rig.peer.events()).extracting(Event::kind).contains(Event.Kind.CLOSED);
    }

    @Test
    void aRequestIssuedWhileClosingEndsWithTheUnavailableResultNotAnException() throws Exception {
        client();
        final RequestHandle pending = sendAndAwaitPeer();
        rig.connection.close();
        rig.settleLoop();

        final RequestHandle late = send();

        assertOutcome(late, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        assertThat(pending.result().isDone()).isFalse();
    }

    @Test
    void cancellingWhileClosingEndsWithTheCancelledResult() throws Exception {
        client();
        final RequestHandle pending = sendAndAwaitPeer();
        rig.connection.close();
        rig.settleLoop();

        pending.cancel();

        assertOutcome(pending, Status.CANCELLED, Certainty.UNKNOWN);
    }

    @Test
    void whenThePeerDropsTheConnectionTheNoticeCarriesTheEndOfStreamException() throws Exception {
        client();
        final RequestHandle pending = sendAndAwaitPeer();

        rig.peerHangsUp();

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        assertOutcome(pending, Status.UNAVAILABLE, Certainty.UNKNOWN);
    }

    @Test
    void whenThePeerHangsUpWhileClosingTheNoticeIsOneDisconnectWithTheEndOfStreamException() throws Exception {
        client();
        final RequestHandle pending = sendAndAwaitPeer();
        rig.connection.close();
        rig.settleLoop();

        rig.peerHangsUp();

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isInstanceOf(EOFException.class);
        assertOutcome(pending, Status.UNAVAILABLE, Certainty.UNKNOWN);
    }

    @Test
    void aReadFailureIsCarriedInTheNotice() throws Exception {
        client();
        final IOException failure = new IOException("읽기 실패");

        rig.onLoop(() -> rig.channel.pipeline().fireExceptionCaught(failure));

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).containsSame(failure);
    }

    @Test
    void aWriteFailureIsCarriedInTheNotice() throws Exception {
        client();
        rig.channel.failWrites();

        send();

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        assertThat(notice.cause()).get().isInstanceOf(IOException.class);
    }

    @Test
    void afterTheCloseExchangeTheEngineClosesOnlyItsOutputAndEndsOnceThePeerHangsUp() throws Exception {
        client();

        rig.connection.close();

        NettyRig.awaitTrue(rig.peer::ended);
        assertThat(rig.closed()).isFalse();

        rig.peerHangsUp();

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.cause()).isEmpty();
    }

    @Test
    void aReadFailureAfterClosedIsNotANewNotice() throws Exception {
        client();
        rig.connection.close();
        NettyRig.awaitTrue(rig.peer::ended);

        rig.onLoop(() -> rig.channel.pipeline().fireExceptionCaught(new IOException("읽기 실패")));

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.cause()).isEmpty();
    }

    @Test
    void aWriteFailureRightAfterClosedIsNeitherInTheNoticeNorANewOne() throws Exception {
        client();
        rig.channel.failWrites();

        rig.inject(rig.peer.runDetached(endpoint -> endpoint.close(0)));
        rig.tick(FINISH_MS + 5);

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        assertThat(notice.cause()).isEmpty();
    }

    @Test
    void closeAndEndOfStreamReadTogetherAreOneCloseNoticeWithoutAnIoException() throws Exception {
        client();
        rig.inject(rig.peer.runDetached(endpoint -> endpoint.close(0)));
        rig.peerHangsUp();

        final CloseNotice notice = notice();

        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.CLOSE);
        assertThat(notice.sender()).contains(CloseNotice.Sender.PEER);
        assertThat(notice.cause()).isEmpty();
    }

    @Test
    void anInputTheEndpointRejectsEndsTheConnectionAndPendingRequestsGetTheCoreResult() throws Exception {
        client();
        final RequestHandle pending = sendAndAwaitPeer();

        rig.inject(new byte[] {0, 0, 0, 1, 0, 0, 0, 0});
        rig.tick(FINISH_MS + 5);

        final CloseNotice notice = notice();
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        assertThat(notice.sender()).contains(CloseNotice.Sender.LOCAL);
        assertOutcome(pending, Status.UNAVAILABLE, Certainty.UNKNOWN);
    }

    @Test
    void aRequestOverThePeersConcurrentStreamLimitEndsAtOnceWithUnavailableAndNotProcessed() throws Exception {
        rig = NettyEngineRig.client(new NettyEngineRig.Tuning().peerConfig(config -> config.maxConcurrentStreams(1)));
        final RequestHandle first = sendAndAwaitPeer();

        final RequestHandle second = send();

        assertOutcome(second, Status.UNAVAILABLE, Certainty.NOT_PROCESSED);
        assertThat(first.result().isDone()).isFalse();
        assertThat(rig.closed()).isFalse();
    }
}
