package io.github.ppzxc.strand.integration.app;

import java.util.stream.Stream;

final class RigKind {
    private final boolean netty;
    private final boolean tls;

    private RigKind(final boolean netty, final boolean tls) {
        this.netty = netty;
        this.tls = tls;
    }

    static Stream<RigKind> all() {
        return Stream.of(
                new RigKind(false, false), new RigKind(false, true), new RigKind(true, false), new RigKind(true, true));
    }

    static Stream<RigKind> tls() {
        return all().filter(kind -> kind.tls);
    }

    static Stream<RigKind> netty() {
        return all().filter(kind -> kind.netty);
    }

    boolean isNetty() {
        return netty;
    }

    boolean isTls() {
        return tls;
    }

    Rig open(final Spec spec) throws Exception {
        return netty ? new NettyRig(tls, spec) : new NioRig(tls, spec);
    }

    Rig open() throws Exception {
        return open(new Spec());
    }

    @Override
    public String toString() {
        return (netty ? "netty" : "nio") + (tls ? "/tls" : "/tcp");
    }
}
