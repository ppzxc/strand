package io.github.ppzxc.strand.netty.internal;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSession;
import org.jspecify.annotations.NullMarked;

/// Records TLS packet and application buffer sizes.
@NullMarked
public final class TlsSizes {
    private final int applicationBufferSize;
    private final int packetBufferSize;

    private TlsSizes(final int applicationBufferSize, final int packetBufferSize) {
        this.applicationBufferSize = applicationBufferSize;
        this.packetBufferSize = packetBufferSize;
    }

    public static TlsSizes of(final SSLContext context) {
        final SSLEngine engine = context.createSSLEngine();
        try {
            final SSLSession session = engine.getSession();
            return new TlsSizes(session.getApplicationBufferSize(), session.getPacketBufferSize());
        } finally {
            engine.closeOutbound();
        }
    }

    public int applicationBufferSize() {
        return applicationBufferSize;
    }

    public int packetBufferSize() {
        return packetBufferSize;
    }
}
