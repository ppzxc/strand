package io.github.ppzxc.strand.nio.internal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;

public final class TlsRecords {
    private static final int RECORD_SPACE = 1 << 16;

    private TlsRecords() {}

    public static SSLEngine server(final String protocol) {
        final SSLEngine engine = TlsEngines.server(TlsTestSupport.server());
        engine.setEnabledProtocols(new String[] {protocol});
        return engine;
    }

    public static void handshake(final TlsPassage client, final TlsPassage server) throws IOException {
        for (int round = 0; round < 20; round++) {
            client.await(0);
            server.await(0);
        }
        if (!client.handshakeComplete() || !server.handshakeComplete()) {
            throw new AssertionError("TLS 핸드셰이크가 끝나지 않았다");
        }
    }

    public static byte[] wrap(final SSLEngine engine, final byte[] plain) throws SSLException {
        final ByteBuffer record = ByteBuffer.allocate(RECORD_SPACE);
        engine.wrap(ByteBuffer.wrap(plain), record);
        return Arrays.copyOf(record.array(), record.position());
    }

    public static byte[] corrupted(final SSLEngine engine) throws SSLException {
        final byte[] record = wrap(engine, new byte[1]);
        record[record.length - 1] ^= 1;
        return record;
    }

    public static byte[] closeNotify(final SSLEngine engine) throws SSLException {
        engine.closeOutbound();
        return wrap(engine, new byte[0]);
    }

    public static byte[] joined(final byte[]... parts) {
        byte[] all = new byte[0];
        for (final byte[] part : parts) {
            all = InMemoryState.concat(all, part);
        }
        return all;
    }
}
