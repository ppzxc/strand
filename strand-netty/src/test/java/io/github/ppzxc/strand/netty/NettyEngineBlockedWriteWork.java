package io.github.ppzxc.strand.netty;

import java.time.Duration;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyEngineBlockedWriteWork {
    final Duration ackSlice = Duration.ofMillis(400);
}
