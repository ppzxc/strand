package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Field;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class NettyEngineSetupBranchTest {
    @Test
    void anExceptionBeforeTheChannelIsActiveEndsThePreparation()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final LimitedChannel channel = setup.transportChannel();
            rig.loop().registerChannel();
            rig.loop().onLoop(() -> channel.pipeline().fireExceptionCaught(new IOException("활성화 전 오류")));

            assertThat(NettyEngineSetupBranchSupport.failureOf(rig))
                    .isInstanceOf(IOException.class)
                    .hasMessage("활성화 전 오류");
        }
    }

    @Test
    void aSecondFailureBeforeTheChannelIsActiveKeepsTheFirstCause()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final LimitedChannel channel = setup.transportChannel();
            rig.loop().registerChannel();

            rig.loop().onLoop(() -> {
                channel.pipeline().fireExceptionCaught(new IOException("첫 원인"));
                channel.pipeline().fireExceptionCaught(new IOException("두 번째 원인"));
            });

            assertThat(NettyEngineSetupBranchSupport.failureOf(rig)).hasMessage("첫 원인");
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

            softly.assertThat(NettyEngineSetupBranchSupport.failureOf(rig))
                    .isInstanceOf(ConnectionAttemptCancelledException.class);
            softly.assertAll();
        }
    }

    @Test
    void aCancelDeliveredAfterThePreparationEndedChangesNothing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException,
                    ReflectiveOperationException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            final Field field = ConnectionFacade.class.getDeclaredField("engine");
            AccessController.doPrivileged((PrivilegedAction<@Nullable Void>) () -> {
                field.setAccessible(true);
                return null;
            });
            final ConnectionEngine engine = (ConnectionEngine) field.get(connection);

            engine.cancelAttempt();
            rig.peer().settle();

            assertThat(connection.closed().isDone()).isFalse();
        }
    }

    @Test
    void anExceptionOnAnActiveConnectionEndsItThroughTheTransport()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyRigSetup setup = rig.setup();
            final LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.loop().onLoop(() -> channel.pipeline().fireExceptionCaught(new IOException("전송 오류")));

            NettyRigSupport.awaitTrue(() -> connection.closed().isDone());
            assertThat(connection.closed().isDone()).isTrue();
        }
    }

    @Test
    void aPreparationDeadlineThatPassesBeforeTheFirstAddressIsTriedEndsTheAttempt()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.loop().onLoop(() -> {
                connection.startClient(rig.target);
                rig.loop().advance(Duration.ofHours(2));
            });

            assertThat(NettyEngineSetupBranchSupport.failureOf(rig))
                    .isInstanceOf(PreparationDeadlineExceededException.class);
        }
    }

    @Test
    void aChannelThatIsAlreadyRegisteredFailsTheClientRegistration()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.loop().registerChannel();

            connection.startClient(rig.target);

            assertThat(NettyEngineSetupBranchSupport.failureOf(rig)).isNotNull();
        }
    }

    @Test
    void aChannelThatIsAlreadyRegisteredFailsTheServerRegistration()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.loop().registerChannel();

            connection.startServer();

            assertThat(NettyEngineSetupBranchSupport.failureOf(rig)).isNotNull();
        }
    }

    @Test
    void anUnresolvedTargetFailsWhenNoResolveSlotIsLeft()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            final NettyRigSetup setup = rig.setup();
            connection.startClient(setup.unresolvedTargetWithNoResolveCapacity("some-host"));

            assertThat(NettyEngineSetupBranchSupport.failureOf(rig)).isInstanceOf(IOException.class);
        }
    }

    @Test
    void aChannelClosedWithoutAnyCauseEndsThePreparationAndLaterAddressesAreNotTried()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.loop().registerChannel();
            channel.close().sync();

            assertThat(NettyEngineSetupBranchSupport.failureOf(rig)).isInstanceOf(IllegalStateException.class);
            connection.startClient(rig.target);
            rig.loop().settleLoop();

            NettyRigSupport.awaitTrue(() -> !channel.isRegistered());
        }
    }
}
