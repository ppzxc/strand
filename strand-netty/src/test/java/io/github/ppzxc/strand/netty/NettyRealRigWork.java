package io.github.ppzxc.strand.netty;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyRealRigWork {
    static final Logger LOGGER = Logger.getLogger(NettyRealRig.class.getName());

    @Nullable
    AppFixture fixture;

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    @Nullable
    NettyStrandServer server;

    @Nullable
    Listener listener;

    NettyRealRig.@Nullable PausableRelay relay;

    final NettyRealRig.RecordingChannel recording = new NettyRealRig.RecordingChannel();

    @Nullable
    NettyStrandConnection connection;
}
