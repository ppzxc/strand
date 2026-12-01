package io.github.ppzxc.strand.integration;

import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
enum Transport {
    NIO,
    NETTY;

    Wire wire() {
        switch (this) {
            case NIO:
                return new NioWire();
            case NETTY:
                return new NettyWire();
        }
        throw new AssertionError(this);
    }

    boolean observesPassage() {
        return this == NIO;
    }

    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
