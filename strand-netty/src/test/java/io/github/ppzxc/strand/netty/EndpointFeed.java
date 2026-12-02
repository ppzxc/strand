package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.CollectionSpace;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointDriver;
import io.github.ppzxc.strand.core.internal.Event;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.WeakHashMap;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class EndpointFeed {
    private static final CollectionSpace SPACE = CollectionSpace.of(1 << 16, 1 << 16);
    private static final Map<Endpoint, EndpointDriver> DRIVERS = Collections.synchronizedMap(new WeakHashMap<>());

    private EndpointFeed() {}

    private static EndpointDriver driver(final Endpoint endpoint) {
        return DRIVERS.computeIfAbsent(
                endpoint,
                e -> EndpointDriver.create(e)
                        .anonymousOnly(OptionalLong.empty())
                        .space(SPACE)
                        .eventBatch(1024)
                        .eagerEvents(true)
                        .unitsPerReceive(64));
    }

    static List<Event> receive(final Endpoint endpoint, final byte[] bytes) {
        final EndpointDriver driver = driver(endpoint);
        driver.receiveStream(bytes);
        return driver.takeEvents();
    }

    static List<Event> drain(final Endpoint endpoint) {
        return driver(endpoint).takeEvents();
    }
}
