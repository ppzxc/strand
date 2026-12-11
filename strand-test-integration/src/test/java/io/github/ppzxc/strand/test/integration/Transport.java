package io.github.ppzxc.strand.test.integration;

import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
enum Transport {
    NIO,
    NETTY;

    TransportWire wire() {
        final TransportWire wire;
        switch (this) {
            case NIO:
                wire = new NioWire();
                break;
            case NETTY:
                wire = new NettyWire();
                break;
            default:
                throw new AssertionError(this);
        }
        return wire;
    }

    boolean observesPassage() {
        return this == NIO;
    }

    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
