package io.github.ppzxc.strand.core.internal;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Session fields and authentication collection for an endpoint driver. */
@NullMarked
abstract class DriverSession {
    final Endpoint endpointUnderTest;
    final List<Event> events = new ArrayList<>();
    EndpointDriver.@Nullable Authentication authenticator;
    CollectionSpace collectionSpace = EndpointDriver.ROOMY;
    int eventBatchLimit = Integer.MAX_VALUE;
    int receiveUnitLimit = Integer.MAX_VALUE;
    boolean messageInput;
    boolean eager;
    boolean answered;
    long elapsedNanos;
    int written;

    DriverSession(final Endpoint endpoint) {
        this.endpointUnderTest = endpoint;
    }

    abstract boolean isDriverSession();

    final void requireCollection(final int consumed) {
        if (collectEvents() == 0 && consumed == 0) {
            throw new IllegalStateException("수거 공간이 출력으로 막혔다");
        }
    }

    final void afterInput() {
        if (eager || (authenticator != null && !answered)) {
            collectEvents();
        }
    }

    final void afterActivity() {
        if (eager) {
            collectEvents();
        }
    }

    final int collectEvents() {
        int collected = 0;
        while (true) {
            final List<Event> batch = endpointUnderTest.drainEvents(eventBatchLimit);
            if (batch.isEmpty()) {
                return collected;
            }
            collected += batch.size();
            for (final Event event : batch) {
                if (authenticator != null && event.kind() == Event.Kind.AUTHENTICATION_REQUIRED) {
                    decideAuthentication(authenticator, event);
                } else {
                    events.add(event);
                }
            }
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "Authentication.decide declares no checked failure, so every thrown failure becomes a transient auth result.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    final void decideAuthentication(final EndpointDriver.Authentication auth, final Event event) {
        AuthDecision decision;
        try {
            decision = auth.decide(event.authenticationMechanism().orElse(""), event.body());
        } catch (RuntimeException e) {
            decision = AuthDecision.TRANSIENT_FAILURE;
        }
        endpointUnderTest.completeAuthentication(event.authenticationId(), decision, auth.credentialLifetimeSeconds());
        answered = true;
    }
}
