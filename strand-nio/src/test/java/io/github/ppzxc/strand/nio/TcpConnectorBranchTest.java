package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TcpConnectorBranchTest extends TcpConnectorBranchFixture {
    @Test
    void anEmptyResolutionFailsAsUnknownHost() {
        final TcpConnector connector = connector(unresolved(1), host -> new InetAddress[0], System::nanoTime);

        assertThatThrownBy(() -> connector.open(10 * SECOND)).isInstanceOf(UnknownHostException.class);
    }

    @Test
    void aFailedTargetFallsThroughToTheNextAndThenReportsTheLastFailure()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final int port = closedPort();
        final InetAddress loopback = InetAddress.getLoopbackAddress();
        final TcpConnector connector =
                connector(unresolved(port), host -> new InetAddress[] {loopback, loopback}, System::nanoTime);

        softly.assertThatThrownBy(() -> connector.open(10 * SECOND)).isInstanceOf(IOException.class);
        softly.assertThat(state.cancelRequested()).isFalse();
        softly.assertAll();
    }

    @Test
    void aFailureAfterACancelIsRethrownInsteadOfBeingRememberedForTheNextTarget()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final InetAddress loopback = InetAddress.getLoopbackAddress();
        final TcpConnector connector =
                connector(new InetSocketAddress(loopback, closedPort()), host -> new InetAddress[0], System::nanoTime);

        softly.assertThat(state.cancel()).isTrue();

        softly.assertThatThrownBy(() -> connector.open(10 * SECOND)).isInstanceOf(IOException.class);
        softly.assertAll();
    }

    @Test
    void anExhaustedResolveSlotFailsWithResourceExhausted() {
        final SoftAssertions softly = new SoftAssertions();
        final long limit = owner.usage(Resource.RESOLVE_TASKS).limit();
        softly.assertThat(owner.tryReserve(Resource.RESOLVE_TASKS, limit)).isTrue();
        final TcpConnector connector = connector(unresolved(1), host -> new InetAddress[0], System::nanoTime);

        softly.assertThatThrownBy(() -> connector.open(10 * SECOND))
                .isInstanceOf(IOException.class)
                .hasCauseInstanceOf(ResourceExhaustedException.class);
        softly.assertAll();
    }

    @Test
    void aDeadlinePassedWhileWaitingForResolutionTimesOutWithoutWaiting() {
        final AtomicLong calls = new AtomicLong();

        final LongSupplier clock = () -> calls.getAndIncrement() == 0 ? 0 : 100 * SECOND;
        final TcpConnector connector = connector(unresolved(1), host -> new InetAddress[0], clock);

        assertThatThrownBy(() -> connector.open(SECOND))
                .isInstanceOf(SocketTimeoutException.class)
                .hasCauseInstanceOf(TimeoutException.class);
    }

    @Test
    void aRuntimeFailureOfTheResolverSurfacesUnchanged() {
        final IllegalStateException failure = new IllegalStateException("해석 실패");
        final TcpConnector connector = connector(
                unresolved(1),
                host -> {
                    throw failure;
                },
                System::nanoTime);

        assertThatThrownBy(() -> connector.open(10 * SECOND)).isSameAs(failure);
    }

    @Test
    void anErrorFromTheResolverSurfacesUnchanged() {
        final AssertionError failure = new AssertionError("해석 오류");
        final TcpConnector connector = connector(
                unresolved(1),
                host -> {
                    throw failure;
                },
                System::nanoTime);

        assertThatThrownBy(() -> connector.open(10 * SECOND)).isSameAs(failure);
    }

    @Test
    void anUnknownHostExceptionFromTheResolverSurfacesUnchanged() {
        final UnknownHostException failure = new UnknownHostException("호스트를 찾지 못했다");
        final TcpConnector connector = connector(
                unresolved(1),
                host -> {
                    throw failure;
                },
                System::nanoTime);

        assertThatThrownBy(() -> connector.open(10 * SECOND)).isSameAs(failure);
    }
}
