package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSession;
import org.jspecify.annotations.NullMarked;

/** Reports the TLS session buffer sizes required by a passage. */
@NullMarked
public final class TlsSizes {
    private final int appSize;
    private final int packetSize;

    private TlsSizes(final int appSize, final int packetSize) {
        this.appSize = appSize;
        this.packetSize = packetSize;
    }

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "of is the standard static-factory name for TLS buffer sizes.",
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
        return appSize;
    }

    public int packetBufferSize() {
        return packetSize;
    }
}
