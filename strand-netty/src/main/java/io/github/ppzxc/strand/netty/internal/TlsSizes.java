package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSession;
import org.jspecify.annotations.NullMarked;

/// Records TLS packet and application buffer sizes.
@NullMarked
public final class TlsSizes {
    private final int appCapacity;
    private final int packetCapacity;

    private TlsSizes(final int appSize, final int packetBufferSize) {
        this.appCapacity = appSize;
        this.packetCapacity = packetBufferSize;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static TlsSizes of(final SSLContext context) {
        final SSLEngine engine = context.createSSLEngine();
        try {
            final SSLSession session = session(engine);
            return new TlsSizes(session.getApplicationBufferSize(), session.getPacketBufferSize());
        } finally {
            engine.closeOutbound();
        }
    }

    private static SSLSession session(final SSLEngine engine) {
        return engine.getSession();
    }

    public int applicationBufferSize() {
        return appCapacity;
    }

    public int packetBufferSize() {
        return packetCapacity;
    }
}
