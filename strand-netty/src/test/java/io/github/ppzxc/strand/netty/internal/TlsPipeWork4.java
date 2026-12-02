package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class TlsPipeWork4 extends TlsPipeWork3 {
    void handshake() throws IOException {
        for (int round = 0; round < 50 && !(client.handshakeComplete() && server.handshakeComplete()); round++) {
            client.pump();
            deliver(toServer, server);
            server.pump();
            deliver(toClient, client);
        }
        assertThat(client.handshakeComplete()).isTrue();
        assertThat(server.handshakeComplete()).isTrue();
    }
}
