package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.PolicyException;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.Queue;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason =
                "TlsPipe inherits handshakeComplete from this package-private type so the pipe stays within the method limit.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class TlsHandshake {
    final SSLEngine engine;
    final TlsPipe.WriteSink sink;
    final ByteBufAllocator allocator;
    final int packetSize;
    final ByteBuffer netIn;
    ByteBuffer appBuffer;
    final Queue<ByteBuf> outQueue = new ArrayDeque<>(2);
    Optional<ByteBuf> dataOut = Optional.empty();
    Optional<ByteBuf> controlOut = Optional.empty();
    final Queue<byte[]> readyPlain = new ArrayDeque<>();
    final boolean requireAlpn;
    boolean handshakeDone;
    boolean peerEndedState;
    boolean closeNotified;

    TlsHandshake(
            final SSLEngine engine,
            final TlsSizes sizes,
            final ByteBufAllocator allocator,
            final TlsPipe.WriteSink sink,
            final boolean requireAlpn)
            throws SSLException {
        this.requireAlpn = requireAlpn;
        this.engine = engine;
        this.sink = sink;
        this.allocator = allocator;
        this.packetSize = sizes.packetBufferSize();
        this.netIn = ByteBuffer.allocate(2 * packetSize);
        this.netIn.flip();
        this.appBuffer = ByteBuffer.allocate(sizes.applicationBufferSize());
        engine.beginHandshake();
    }

    public boolean handshakeComplete() {
        return handshakeDone;
    }
}
