package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.Passage;
import io.github.ppzxc.strand.nio.internal.TcpPassage;
import io.github.ppzxc.strand.nio.internal.TlsEngines;
import io.github.ppzxc.strand.nio.internal.TlsPassage;
import io.github.ppzxc.strand.nio.internal.TlsSizes;
import java.io.IOException;
import java.nio.channels.SocketChannel;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO facade code intentionally depends on its private internal implementation package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class PassageFactory {
    private PassageFactory() {}

    static Passage open(
            final SocketChannel channel,
            final @Nullable SSLContext context,
            final @Nullable String clientHost,
            final int clientPort)
            throws IOException {
        return context == null ? openTcp(channel) : openTls(channel, context, clientHost, clientPort);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A TCP passage that fails to open must close the unowned socket and propagate that failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static TcpPassage openTcp(final SocketChannel channel) throws IOException {
        try {
            return TcpPassage.of(channel);
        } catch (IOException | RuntimeException e) {
            closeQuietly(channel);
            throw e;
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "A TLS passage that fails to open must close the unowned transport and propagate that failure.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static TlsPassage openTls(
            final SocketChannel channel,
            final SSLContext context,
            final @Nullable String clientHost,
            final int clientPort)
            throws IOException {
        TcpPassage tcp = null;
        try {
            final TlsSizes sizes = TlsSizes.of(context);
            tcp = TcpPassage.of(channel, sizes.packetBufferSize());
            final SSLEngine engine = clientHost == null
                    ? TlsEngines.server(context)
                    : TlsEngines.client(context, clientHost, clientPort);
            return new TlsPassage(tcp, engine, sizes);
        } catch (IOException | RuntimeException e) {
            if (tcp != null) {
                tcp.close();
            } else {
                closeQuietly(channel);
            }
            throw e;
        }
    }

    @SuppressWarnings("EmptyCatch")
    @PolicyException(
            rule = "EmptyCatch",
            reason = "Channel cleanup must preserve the primary passage-creation failure when close also fails.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void closeQuietly(final SocketChannel channel) {
        try {
            channel.close();
        } catch (IOException ignored) {

        }
    }
}
