package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

class NettyEngineSetupBranchMoreTest {
    @Test
    void inboundEventsOtherThanBytesAreIgnoredAndActivationIsNotRepeated()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyRigSetup setup = rig.setup();
            final LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            rig.loop().onLoop(() -> {
                channel.pipeline().fireChannelRead("바이트가 아닌 메시지");
                channel.pipeline().fireChannelActive();
            });

            rig.peer().settle();
            assertThat(connection.closed().isDone()).isFalse();
        }
    }

    @Test
    void inboundEventsAfterTheConnectionIsStoppedAreIgnored()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.client()) {
            final NettyRigSetup setup = rig.setup();
            final LimitedChannel channel = setup.transportChannel();
            final NettyStrandConnection connection = Objects.requireNonNull(rig.connection);
            connection.abort();
            NettyRigSupport.awaitTrue(() -> connection.closed().isDone());

            rig.loop().onLoop(() -> {
                channel.pipeline().fireChannelActive();
                channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(new byte[] {1, 2, 3}));
            });
            rig.loop().settleLoop();

            assertThat(connection.closed().isDone()).isTrue();
        }
    }

    @Test
    void bytesBeforeTheChannelIsActiveAreIgnored()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try (NettyRig rig = NettyRig.idle()) {
            final NettyRigSetup setup = rig.setup();
            final LimitedChannel channel = setup.transportChannel();
            final CompletableFuture<NettyStrandConnection> ready = setup.readiness();
            rig.loop().registerChannel();

            rig.loop().onLoop(() -> channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(new byte[] {1})));
            rig.loop().settleLoop();

            assertThat(ready.isDone()).isFalse();
        }
    }
}
