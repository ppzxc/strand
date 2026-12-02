package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NettyStrandTransportFailureTest {
    private static final Logger LOGGER = Logger.getLogger(NettyStrandTransportFailureTest.class.getName());
    private @Nullable AppFixture fixture;

    @AfterEach
    void cleanUp() {
        if (fixture != null) {
            fixture.close();
        }
    }

    private static Thread resettingPeer(final ServerSocket server) {
        final Thread thread = new Thread(() -> {
            try (Socket socket = server.accept()) {
                socket.getInputStream().read();
                socket.setSoLinger(true, 0);
            } catch (IOException e) {
                LOGGER.log(Level.FINE, "resetting peer socket closed", e);
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    @Test
    void aPeerThatResetsTheConnectionDuringTheHelloIsAPreparationFailureAndTheSlotsComeBack()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        fixture = AppFixture.plain();
        final NettyStrandClient client = fixture.clientBuilder().build();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            resettingPeer(server);

            final Future<NettyStrandConnection> connecting =
                    client.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()));
            final CompletableFuture<NettyStrandConnection> result = AppFixture.completionOf(connecting);

            try {
                result.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
                throw new AssertionError("연결이 성공했다");
            } catch (ExecutionException e) {
                softly.assertThat(e.getCause()).isInstanceOfSatisfying(PreparationFailedException.class, cause -> {
                    final PreparationFailure failure = cause.failure();
                    softly.assertThat(failure.stage()).isEqualTo(PreparationStage.HELLO);
                    softly.assertThat(failure.cause()).isInstanceOf(IOException.class);
                });
            }
        }
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (client.resourceUsage(Resource.TOTAL_CONNECTIONS).current() != 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        softly.assertThat(client.resourceUsage(Resource.TOTAL_CONNECTIONS).current())
                .isZero();
        softly.assertThat(client.resourceUsage(Resource.PREPARING_CONNECTIONS).current())
                .isZero();
        softly.assertAll();
    }

    @Test
    void anAdmissionThatCannotStartTheConnectionReturnsEveryReservation() {
        final SoftAssertions softly = new SoftAssertions();

        fixture = AppFixture.plain();
        final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, fixture.maxFrameSize, null);

        softly.assertThat(ConnectionEngine.admit(budgets, space)).isNull();
        softly.assertThat(owner.usage(Resource.TOTAL_CONNECTIONS).current()).isEqualTo(1);
        softly.assertThat(owner.usage(Resource.PREPARING_CONNECTIONS).current()).isEqualTo(1);
        ConnectionEngine.cancelAdmission(budgets, space);

        softly.assertThat(owner.usage(Resource.TOTAL_CONNECTIONS).current()).isZero();
        softly.assertThat(owner.usage(Resource.PREPARING_CONNECTIONS).current()).isZero();
        softly.assertThat(owner.usage(Resource.FRAME_ASSEMBLY_BYTES).current()).isZero();
        softly.assertThat(CloseNotice.disconnected(null).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        softly.assertAll();
    }
}
