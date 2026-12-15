package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.RequestHandle;

class NettyEngineConnectionEndWork3 extends NettyEngineConnectionEndWork2 {
    RequestHandle sendAndAwaitPeer() throws InterruptedException {
        final RequestHandle handle = send();
        rig.awaitPeerRequests(1);
        return handle;
    }
}
