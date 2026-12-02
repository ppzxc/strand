package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.lang.reflect.Field;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineSetupBranchTest {

    private static Throwable failureOf(final NettyRig rig) {
        final NettyRigSetup setup = rig.setup();
        final CompletableFuture<NettyStrandConnection> ready = setup.readiness();
        assertThatThrownBy(() -> ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
        try {
            ready.get();
            throw new AssertionError("준비가 실패해야 한다");
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void anExceptionBeforeTheChannelIsActiveEndsThePreparation()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final NettyRig.LimitedChannel channel = setup.transportChannel();
            rig.registerChannel();
            rig.onLoop(() -> channel.pipeline().fireExceptionCaught(new IOException("활성화 전 오류")));

            assertThat(failureOf(rig)).isInstanceOf(IOException.class).hasMessage("활성화 전 오류");
        }
    }

    @Test
    void aSecondFailureBeforeTheChannelIsActiveKeepsTheFirstCause()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final NettyRig.LimitedChannel channel = setup.transportChannel();
            rig.registerChannel();

            rig.onLoop(() -> {
                channel.pipeline().fireExceptionCaught(new IOException("첫 원인"));
                channel.pipeline().fireExceptionCaught(new IOException("두 번째 원인"));
            });

            assertThat(failureOf(rig)).hasMessage("첫 원인");
        }
    }

    @Test
    void aCancelRequestedBeforeTheEngineIsBoundIsDeliveredWhenItBinds()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final ConnectAttemptState state = new ConnectAttemptState();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            final NettyRigSetup setup = rig.setup();
            setup.bindAttempt(state);
            final SoftAssertions softly = new SoftAssertions();
            softly.assertThat(state.cancel()).isTrue();

            connection.startClient(rig.target);

            softly.assertThat(failureOf(rig)).isInstanceOf(ConnectionAttemptCancelledException.class);
            softly.assertAll();
        }
    }

    @Test
    void aCancelDeliveredAfterThePreparationEndedChangesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException,
                    ReflectiveOperationException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            final Field field = NettyStrandConnection.class.getDeclaredField("engine");
            AccessController.doPrivileged((PrivilegedAction<@Nullable Void>) () -> {
                field.setAccessible(true);
                return null;
            });
            final ConnectionEngine engine = (ConnectionEngine) field.get(connection);

            engine.cancelAttempt();
            rig.settle();

            assertThat(connection.closed().isDone()).isFalse();
        }
    }

    @Test
    void anExceptionOnAnActiveConnectionEndsItThroughTheTransport()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyRigSetup setup = rig.setup();
            final NettyRig.LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.onLoop(() -> channel.pipeline().fireExceptionCaught(new IOException("전송 오류")));

            NettyRig.awaitTrue(() -> connection.closed().isDone());
            assertThat(connection.closed().isDone()).isTrue();
        }
    }

    @Test
    void aPreparationDeadlineThatPassesBeforeTheFirstAddressIsTriedEndsTheAttempt()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.onLoop(() -> {
                connection.startClient(rig.target);
                rig.advance(Duration.ofHours(2));
            });

            assertThat(failureOf(rig)).isInstanceOf(PreparationDeadlineExceededException.class);
        }
    }

    @Test
    void aChannelThatIsAlreadyRegisteredFailsTheClientRegistration()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.registerChannel();

            connection.startClient(rig.target);

            assertThat(failureOf(rig)).isNotNull();
        }
    }

    @Test
    void aChannelThatIsAlreadyRegisteredFailsTheServerRegistration()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.registerChannel();

            connection.startServer();

            assertThat(failureOf(rig)).isNotNull();
        }
    }

    @Test
    void anUnresolvedTargetFailsWhenNoResolveSlotIsLeft()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            final NettyRigSetup setup = rig.setup();
            connection.startClient(setup.unresolvedTargetWithNoResolveCapacity("some-host"));

            assertThat(failureOf(rig)).isInstanceOf(IOException.class);
        }
    }

    @Test
    void aChannelClosedWithoutAnyCauseEndsThePreparationAndLaterAddressesAreNotTried()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final NettyRig.LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.registerChannel();
            channel.close().sync();

            assertThat(failureOf(rig)).isInstanceOf(IllegalStateException.class);
            connection.startClient(rig.target);
            rig.settleLoop();

            NettyRig.awaitTrue(() -> !channel.isRegistered());
        }
    }

    @Test
    void inboundEventsOtherThanBytesAreIgnoredAndActivationIsNotRepeated()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyRigSetup setup = rig.setup();
            final NettyRig.LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.onLoop(() -> {
                channel.pipeline().fireChannelRead("바이트가 아닌 메시지");
                channel.pipeline().fireChannelActive();
            });

            rig.settle();
            assertThat(connection.closed().isDone()).isFalse();
        }
    }

    @Test
    void inboundEventsAfterTheConnectionIsStoppedAreIgnored()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyRigSetup setup = rig.setup();
            final NettyRig.LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            connection.abort();
            NettyRig.awaitTrue(() -> connection.closed().isDone());

            rig.onLoop(() -> {
                channel.pipeline().fireChannelActive();
                channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(new byte[] {1, 2, 3}));
            });
            rig.settleLoop();

            assertThat(connection.closed().isDone()).isTrue();
        }
    }

    @Test
    void bytesBeforeTheChannelIsActiveAreIgnored()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final NettyRig.LimitedChannel channel = setup.transportChannel();
            final CompletableFuture<NettyStrandConnection> ready = setup.readiness();
            rig.registerChannel();

            rig.onLoop(() -> channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(new byte[] {1})));
            rig.settleLoop();

            assertThat(ready.isDone()).isFalse();
        }
    }
}
