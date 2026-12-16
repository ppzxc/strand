package io.github.ppzxc.strand.netty;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.logging.Logger;

@SuppressWarnings("NullAway.Init")
class NettyRealRigWork {
    static final Logger LOGGER = Logger.getLogger(NettyRealRig.class.getName());

    AppFixture fixture;

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    NettyStrandServer server;

    Listener listener;

    NettyRealRig.PausableRelay relay;

    final NettyRealRig.RecordingChannel recording = new NettyRealRig.RecordingChannel();

    NettyStrandConnection connection;
}
