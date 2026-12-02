package io.github.ppzxc.strand.netty.internal;

import io.netty.buffer.UnpooledByteBufAllocator;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.NullMarked;

@NullMarked
class TlsPipeWork {
    static final String LOCALHOST = "localhost";
    static final byte[] HELLO = "hello strand".getBytes(StandardCharsets.UTF_8);
    final TlsPipeTest.CapturedWire toServer = new TlsPipeTest.CapturedWire();
    final TlsPipeTest.CapturedWire toClient = new TlsPipeTest.CapturedWire();
    final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
    TlsSizes sizes;
    TlsPipe client;
    TlsPipe server;
}
