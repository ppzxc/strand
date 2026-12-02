package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyStrandPreparationFailureWork {
    static final String SECRET = "TOP-SECRET-TOKEN";
    final TrackedResources closeables = new TrackedResources();
}
