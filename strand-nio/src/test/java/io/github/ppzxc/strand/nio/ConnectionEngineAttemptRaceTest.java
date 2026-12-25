package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.nio.internal.InMemoryPassage;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class ConnectionEngineAttemptRaceTest extends ConnectionEngineAttemptFixture {
    @Test
    void aCancelAcceptedWhileThePassageIsOpeningEndsTheConnectionAndReturnsItsSlots()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final NioStrandConnection connection = silentPeerConnection(
                ConnectionParams.Role.CLIENT,
                () -> softly.assertThat(attempt.cancel()).isTrue());

        connection.start();

        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(owner.usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertThat(owner.usage(Resource.PREPARING_CONNECTIONS).current()).isZero();
        softly.assertAll();
    }

    @Test
    void aCancelAcceptedWhileThePeersLastAnswerIsStillUnreadFailsTheAttemptAsCancelled()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        assertCancelledWhenTheEngineReadsAfterTheCancel(EngineRigPeerWire::pump, CloseNotice.Kind.DISCONNECTED);
    }

    @Test
    void aCancelAcceptedWhileThePeersCloseIsStillUnreadFailsTheAttemptAsCancelled()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        assertCancelledWhenTheEngineReadsAfterTheCancel(
                peer -> {
                    peer.close(ErrorCode.INTERNAL_ERROR);
                    peer.pump();
                    peer.hangup();
                },
                CloseNotice.Kind.ERROR_CLOSE);
    }

    private void assertCancelledWhenTheEngineReadsAfterTheCancel(
            final Consumer<EngineRigPeerWire> peerAction, final CloseNotice.Kind closed)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final InMemoryPassage.PassagePair pair = InMemoryPassage.streams();
        final InMemoryPassage passage = closeables.track(pair.first());
        passage.manualTime();
        final EngineRigGatedPassage gate = closeables.track(new EngineRigGatedPassage(passage));
        final EngineRigPeerWire peer = new EngineRigPeerWire(pair.second(), Endpoint.server(EndpointConfig.defaults()));
        final NioStrandConnection connection = connection(ConnectionParams.Role.CLIENT, remaining -> gate);
        connection.start();
        InMemoryPassage.awaitQuiescence(passage);
        peer.pump();
        InMemoryPassage.awaitQuiescence(passage);
        gate.closeGate();
        peerAction.accept(peer);

        softly.assertThat(attempt.cancel()).isTrue();
        gate.openGate();

        softly.assertThat(failure.get(15, TimeUnit.SECONDS).cause())
                .isInstanceOf(ConnectionAttemptCancelledException.class);
        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(closed);
        softly.assertThat(owner.usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertThat(owner.usage(Resource.PREPARING_CONNECTIONS).current()).isZero();
        softly.assertAll();
    }

    @Test
    void anAbortWhileTheServerPassageIsOpeningEndsTheConnectionWithoutWaitingForThePeerOrTheDeadline()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final CompletableFuture<NioStrandConnection> opening = new CompletableFuture<>();
        final NioStrandConnection connection = silentPeerConnection(
                ConnectionParams.Role.SERVER, () -> opening.join().abort());
        opening.complete(connection);

        connection.start();

        softly.assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertThat(owner.usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertAll();
    }
}
