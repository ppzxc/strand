package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyEngineSetupBranchMoreTest {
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
