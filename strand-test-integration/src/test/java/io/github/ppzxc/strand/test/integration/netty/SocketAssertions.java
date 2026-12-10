package io.github.ppzxc.strand.test.integration.netty;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Socket;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class SocketAssertions {
    private SocketAssertions() {}

    static void requireConnected(final Socket socket) {
        assertThat(socket.isConnected())
                .as("the accepted peer socket is connected before writes begin")
                .isTrue();
    }

    static void requireCompleteWrite(final int actual, final int expected) {
        assertThat(actual)
                .as("the socket accepts the complete payload before reading it")
                .isEqualTo(expected);
    }
}
