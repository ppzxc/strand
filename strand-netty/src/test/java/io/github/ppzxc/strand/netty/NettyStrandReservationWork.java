package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyStrandReservationWork {
    final TrackedResources closeables = new TrackedResources();
}
