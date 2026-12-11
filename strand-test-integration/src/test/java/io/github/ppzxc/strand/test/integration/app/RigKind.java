package io.github.ppzxc.strand.test.integration.app;

import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class RigKind {
    private final boolean usesNetty;
    private final boolean tlsEnabled;

    private RigKind(final boolean netty, final boolean tls) {
        this.usesNetty = netty;
        this.tlsEnabled = tls;
    }

    static Stream<RigKind> all() {
        return Stream.of(
                new RigKind(false, false), new RigKind(false, true), new RigKind(true, false), new RigKind(true, true));
    }

    static Stream<RigKind> tls() {
        return all().filter(kind -> kind.tlsEnabled);
    }

    static Stream<RigKind> netty() {
        return all().filter(kind -> kind.usesNetty);
    }

    boolean isNetty() {
        return usesNetty;
    }

    boolean isTls() {
        return tlsEnabled;
    }

    AppRig open(final LimitSpec spec) {
        return usesNetty ? new NettyRig(tlsEnabled, spec) : new NioRig(tlsEnabled, spec);
    }

    AppRig open() {
        return open(new LimitSpec());
    }

    @Override
    public String toString() {
        return (usesNetty ? "netty" : "nio") + (tlsEnabled ? "/tls" : "/tcp");
    }
}
