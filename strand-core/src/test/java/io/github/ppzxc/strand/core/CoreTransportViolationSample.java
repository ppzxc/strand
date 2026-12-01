package io.github.ppzxc.strand.core;

import io.github.ppzxc.strand.netty.TransportType;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class CoreTransportViolationSample {
    TransportType transport() {
        return new TransportType();
    }
}
