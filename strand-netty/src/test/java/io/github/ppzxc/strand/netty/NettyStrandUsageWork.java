package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyStrandUsageWork {
    static final String BODY_PAYLOAD = "body";
    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");
    final TrackedResources closeables = new TrackedResources();
}
