package io.github.ppzxc.strand.core.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;

/** Drives one endpoint through receive, authentication, time, and output. */
@NullMarked
public final class EndpointDriver extends DriverTransport {
    public static final CollectionSpace ROOMY = CollectionSpace.of(Integer.MAX_VALUE, Integer.MAX_VALUE);

    @FunctionalInterface
    public interface Authentication {
        AuthDecision decide(String mechanism, byte[] credentials);

        default OptionalLong credentialLifetimeSeconds() {
            return OptionalLong.empty();
        }
    }

    private EndpointDriver(final Endpoint endpoint) {
        super(endpoint);
    }

    @Override
    boolean isDriverTransport() {
        return true;
    }

    public static EndpointDriver create(final Endpoint endpoint) {
        return new EndpointDriver(endpoint);
    }

    @CanIgnoreReturnValue
    public EndpointDriver authentication(final Authentication authentication) {
        this.authenticator = authentication;
        return this;
    }

    @CanIgnoreReturnValue
    public EndpointDriver anonymousOnly(final OptionalLong lifetimeSeconds) {
        return authentication(new AnonymousAuthentication(lifetimeSeconds));
    }

    @CanIgnoreReturnValue
    public EndpointDriver space(final CollectionSpace space) {
        this.collectionSpace = space;
        return this;
    }

    @CanIgnoreReturnValue
    public EndpointDriver eventBatch(final int eventBatch) {
        this.eventBatchLimit = eventBatch;
        return this;
    }

    @CanIgnoreReturnValue
    public EndpointDriver unitsPerReceive(final int unitsPerReceive) {
        this.receiveUnitLimit = unitsPerReceive;
        return this;
    }

    @CanIgnoreReturnValue
    public EndpointDriver messageChannel(final boolean messageChannel) {
        this.messageInput = messageChannel;
        return this;
    }

    @CanIgnoreReturnValue
    public EndpointDriver eagerEvents(final boolean eager) {
        this.eager = eager;
        return this;
    }

    public Endpoint endpoint() {
        return endpointUnderTest;
    }
}
