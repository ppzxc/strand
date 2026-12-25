package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.TlsEngines;
import io.github.ppzxc.strand.netty.internal.TlsPipe;
import io.github.ppzxc.strand.netty.internal.TlsSizes;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import io.netty.buffer.ByteBufAllocator;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.Nullable;

final class LastWordsWire {
    private static final String HEADERS_END = "\r\n\r\n";

    private final ByteArrayOutputStream wire = new ByteArrayOutputStream();
    private final ByteArrayOutputStream unsealed = new ByteArrayOutputStream();
    private final @Nullable SSLEngine engine;
    private final @Nullable TlsPipe tls;
    private byte[] plain = new byte[0];
    private boolean upgraded;

    LastWordsWire(final boolean secured) throws IOException {
        engine = secured ? TlsEngines.serverWithoutAlpn(TlsTestSupport.server()) : null;
        tls = engine != null
                ? new TlsPipe(
                        engine,
                        TlsSizes.of(TlsTestSupport.server()),
                        ByteBufAllocator.DEFAULT,
                        Channels.newChannel(wire)::write,
                        false)
                : null;
    }

    byte[] receive(final byte[] bytes) throws IOException {
        if (tls == null) {
            keep(bytes);
        } else {
            tls.feed(bytes);
            for (byte[] next = tls.pollPlain(); next != null; next = tls.pollPlain()) {
                keep(next);
            }
        }
        if (!upgraded) {
            upgrade();
        }
        return upgraded ? messages() : new byte[0];
    }

    private void keep(final byte[] bytes) {
        final byte[] joined = Arrays.copyOf(plain, plain.length + bytes.length);
        System.arraycopy(bytes, 0, joined, plain.length, bytes.length);
        plain = joined;
    }

    private void upgrade() {
        final String text = new String(plain, StandardCharsets.US_ASCII);
        final int end = text.indexOf(HEADERS_END);
        if (end >= 0) {
            final String key = Objects.requireNonNull(RawWebSocketHandshake.header(text, "sec-websocket-key"));
            plain = Arrays.copyOfRange(plain, end + HEADERS_END.length(), plain.length);
            upgraded = true;
            write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                            + "Sec-WebSocket-Accept: " + RawWebSocketHandshake.acceptFor(key) + "\r\n"
                            + "Sec-WebSocket-Protocol: strand" + HEADERS_END)
                    .getBytes(StandardCharsets.US_ASCII));
        }
    }

    private byte[] messages() throws IOException {
        final ByteArrayOutputStream joined = new ByteArrayOutputStream();
        final ByteArrayInputStream input = new ByteArrayInputStream(plain);
        int consumed = 0;
        try {
            while (true) {
                final RawWebSocket.Frame frame = RawWebSocket.read(input);
                consumed = plain.length - input.available();
                joined.write(frame.binaryPayload());
            }
        } catch (EOFException e) {
            plain = Arrays.copyOfRange(plain, consumed, plain.length);
        }
        return joined.toByteArray();
    }

    void write(final byte[] bytes) {
        unsealed.write(bytes, 0, bytes.length);
    }

    private void seal() throws IOException {
        final byte[] bytes = unsealed.toByteArray();
        unsealed.reset();
        if (tls == null) {
            wire.write(bytes, 0, bytes.length);
        } else {
            int offset = 0;
            while (offset < bytes.length) {
                offset += tls.writePlain(bytes, offset, bytes.length - offset);
            }
        }
    }

    void writeRaw(final byte[] bytes) throws IOException {
        seal();
        wire.write(bytes, 0, bytes.length);
    }

    void requestNewKeys() throws IOException {
        Objects.requireNonNull(engine, "engine").beginHandshake();
        Objects.requireNonNull(tls, "tls").pump();
    }

    void endTls() throws IOException {
        seal();
        Objects.requireNonNull(tls, "tls").shutdownOutput();
    }

    byte[] take() throws IOException {
        seal();
        final byte[] taken = wire.toByteArray();
        wire.reset();
        return taken;
    }
}
