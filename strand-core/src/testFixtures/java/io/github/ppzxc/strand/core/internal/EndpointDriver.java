package io.github.ppzxc.strand.core.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class EndpointDriver {
    public static final CollectionSpace ROOMY = CollectionSpace.of(Integer.MAX_VALUE, Integer.MAX_VALUE);

    private final Endpoint endpointUnderTest;
    private final List<Event> events = new ArrayList<>();
    private @Nullable Authentication authenticator;
    private CollectionSpace collectionSpace = ROOMY;
    private int eventBatchLimit = Integer.MAX_VALUE;
    private int receiveUnitLimit = Integer.MAX_VALUE;
    private boolean messageInput;
    private boolean eager;
    private boolean answered;
    private long elapsedNanos;
    private int written;

    @FunctionalInterface
    public interface Authentication {
        AuthDecision decide(String mechanism, byte[] credentials);

        default OptionalLong credentialLifetimeSeconds() {
            return OptionalLong.empty();
        }
    }

    private EndpointDriver(final Endpoint endpoint) {
        this.endpointUnderTest = endpoint;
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

    public void receiveStream(final byte[] bytes) {
        int offset = 0;
        while (offset < bytes.length) {
            final ReceiveProgress progress = endpointUnderTest.receiveBounded(
                    bytes, offset, bytes.length - offset, receiveUnitLimit, collectionSpace);
            offset += progress.consumed();
            if (progress.collectionRequired()) {
                requireCollection(progress.consumed());
            } else {
                afterInput();
                if (progress.consumed() == 0) {
                    break;
                }
            }
        }
        afterInput();
    }

    public void receiveUnit(final byte[] unit) {
        while (true) {
            final ReceiveProgress progress = endpointUnderTest.receiveUnit(unit, 0, unit.length, collectionSpace);
            if (!progress.collectionRequired()) {
                break;
            }
            requireCollection(progress.consumed());
        }
        afterInput();
    }

    public void receiveUnsupportedInput() {
        while (true) {
            final ReceiveProgress progress = endpointUnderTest.receiveUnsupportedInput(collectionSpace);
            if (!progress.collectionRequired()) {
                break;
            }
            requireCollection(progress.consumed());
        }
        afterInput();
    }

    private void requireCollection(final int consumed) {
        if (collectEvents() == 0 && consumed == 0) {
            throw new IllegalStateException("수거 공간이 출력으로 막혔다");
        }
    }

    public void advanceMilliseconds(final long milliseconds) {
        if (milliseconds < 0) {
            throw new IllegalArgumentException("경과 시간은 음수일 수 없다: " + milliseconds);
        }
        elapsedNanos += milliseconds * Deadlines.NANOS_PER_MILLI;
        endpointUnderTest.advanceTo(elapsedNanos);
        afterActivity();
    }

    public void settle() {
        afterInput();
    }

    public List<Event> takeEvents() {
        collectEvents();
        final List<Event> taken = new ArrayList<>(events);
        events.clear();
        return taken;
    }

    public List<OutboundMessage> flush() {
        return flush(Long.MAX_VALUE);
    }

    public List<OutboundMessage> flush(final long budgetBytes) {
        final List<OutboundMessage> sent = new ArrayList<>();
        long budget = budgetBytes;
        while (true) {
            final EndpointOutput output = endpointUnderTest.nextOutput();
            if (output == null) {
                break;
            }
            if (messageInput) {
                endpointUnderTest.outputProgress(output.id(), output.length());
                sent.add(output.message());
                continue;
            }
            final int remaining = output.length() - written;
            final int take = (int) Math.min(budget, remaining);
            if (take > 0) {
                endpointUnderTest.outputProgress(output.id(), take);
            }
            budget -= take;
            if (take < remaining) {
                written += take;
                break;
            }
            written = 0;
            sent.add(output.message());
        }
        afterActivity();
        return sent;
    }

    private void afterInput() {
        if (eager || (authenticator != null && !answered)) {
            collectEvents();
        }
    }

    private void afterActivity() {
        if (eager) {
            collectEvents();
        }
    }

    private int collectEvents() {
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

    private void decideAuthentication(final Authentication auth, final Event event) {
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
