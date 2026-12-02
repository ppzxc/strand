package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import org.jspecify.annotations.NullMarked;

/// Lifecycle operations shared by a transport wire.
@NullMarked
public interface WireSession {
    /// Starts the transport handshake.
    void start() throws IOException;

    /// Sends a transport close with the supplied status.
    void sendClose(int status);

    /// Returns whether a close has already been sent.
    boolean closeSent();

    /// Releases transport buffers.
    void release();
}
