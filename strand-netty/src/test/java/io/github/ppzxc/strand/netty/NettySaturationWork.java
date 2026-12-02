package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettySaturationWork {
    static final String FIRST_PAYLOAD = "first";
    static final byte HOLD_BYTE = (byte) 'x';
    static final byte ANSWER_BYTE = (byte) 'b';
    static final byte IGNORE_BYTE = (byte) 'g';
    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");
    final TrackedResources closeables = new TrackedResources();
}
