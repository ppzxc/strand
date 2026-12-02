package io.github.ppzxc.strand.core.internal;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.WeakHashMap;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Drive {
    private static final Map<Endpoint, EndpointDriver> DRIVERS = Collections.synchronizedMap(new WeakHashMap<>());

    private Drive() {}

    private static EndpointDriver newDriver(final Endpoint endpoint) {
        return EndpointDriver.create(endpoint).unitsPerReceive(1);
    }

    static Endpoint server(final EndpointConfig config) {
        final Endpoint endpoint = Endpoint.server(config);
        DRIVERS.put(endpoint, newDriver(endpoint).anonymousOnly(config.getCredentialLifetimeSeconds()));
        return endpoint;
    }

    static Endpoint server(final EndpointConfig config, final EndpointDriver.Authentication authentication) {
        final Endpoint endpoint = Endpoint.server(config);
        final OptionalLong lifetime = config.getCredentialLifetimeSeconds();
        DRIVERS.put(endpoint, newDriver(endpoint).authentication(new EndpointDriver.Authentication() {
            @Override
            public AuthDecision decide(final String mechanism, final byte[] credentials) {
                return authentication.decide(mechanism, credentials);
            }

            @Override
            public OptionalLong credentialLifetimeSeconds() {
                return lifetime;
            }
        }));
        return endpoint;
    }

    private static EndpointDriver driver(final Endpoint endpoint) {
        return DRIVERS.computeIfAbsent(endpoint, Drive::newDriver);
    }

    static void receive(final Endpoint endpoint, final byte[] bytes) {
        driver(endpoint).receiveStream(bytes);
    }

    static void settle(final Endpoint endpoint) {
        driver(endpoint).settle();
    }

    static List<OutboundMessage> drainMessages(final Endpoint endpoint) {
        return driver(endpoint).flush();
    }

    static List<Event> drainEvents(final Endpoint endpoint) {
        return driver(endpoint).takeEvents();
    }

    static EndpointOutput nextOutput(final Endpoint endpoint) {
        return Objects.requireNonNull(endpoint.nextOutput(), "test expected an endpoint output");
    }

    static void advance(final Endpoint endpoint, final long milliseconds) {
        driver(endpoint).advanceMilliseconds(milliseconds);
    }
}
