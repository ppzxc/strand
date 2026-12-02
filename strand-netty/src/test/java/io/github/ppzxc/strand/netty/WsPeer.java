package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import java.io.InputStream;
import java.net.Socket;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class WsPeer extends WsPeerWork4 {
    WsPeer(final Socket socket, final InputStream input, final EndpointConfig config, final boolean autoPump) {
        super();
        this.socket = socket;
        this.input = input;
        this.autoPump = autoPump;
        this.driver = EndpointDriver.create(Endpoint.client(config))
                .anonymousOnly(OptionalLong.empty())
                .space(CollectionSpace.of(1 << 16, 1 << 16))
                .eventBatch(1024)
                .eagerEvents(true)
                .messageChannel(true);
        final Thread thread = new Thread(this::readLoop, "ws-peer");
        thread.setDaemon(true);
        thread.start();
    }
}
