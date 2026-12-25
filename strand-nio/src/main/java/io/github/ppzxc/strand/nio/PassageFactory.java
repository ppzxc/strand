package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.TcpPassage;
import io.github.ppzxc.strand.nio.internal.TlsEngines;
import io.github.ppzxc.strand.nio.internal.TlsPassage;
import io.github.ppzxc.strand.nio.internal.TlsSizes;
import java.io.IOException;
import java.nio.channels.SocketChannel;
import java.util.function.Supplier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class PassageFactory {
    private PassageFactory() {}

    static Passage openClient(
            final SocketChannel channel, final @Nullable SSLContext context, final String host, final int port)
            throws IOException {
        return context == null
                ? openTcp(channel)
                : openTls(channel, context, () -> TlsEngines.client(context, host, port));
    }

    static Passage openServer(final SocketChannel channel, final NioSecurity security) throws IOException {
        final SSLContext context = security.tlsContext();
        return context == null
                ? openTcp(channel)
                : openTls(
                        channel,
                        context,
                        () -> security.requiresClientAuth()
                                ? TlsEngines.mutualServer(context)
                                : TlsEngines.server(context));
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static TcpPassage openTcp(final SocketChannel channel) throws IOException {
        try {
            return TcpPassage.of(channel);
        } catch (IOException | RuntimeException | Error e) {
            closeQuietly(channel);
            throw e;
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static TlsPassage openTls(
            final SocketChannel channel, final SSLContext context, final Supplier<SSLEngine> engine)
            throws IOException {
        TcpPassage tcp = null;
        try {
            final TlsSizes sizes = TlsSizes.of(context);
            tcp = TcpPassage.of(channel, sizes.packetBufferSize());
            return new TlsPassage(tcp, engine.get(), sizes);
        } catch (IOException | RuntimeException | Error e) {
            if (tcp != null) {
                tcp.close();
            } else {
                closeQuietly(channel);
            }
            throw e;
        }
    }

    static void closeQuietly(final SocketChannel channel) {
        try {
            channel.close();
        } catch (IOException ignored) {
            IgnoredFailure.acknowledge();
        }
    }
}
