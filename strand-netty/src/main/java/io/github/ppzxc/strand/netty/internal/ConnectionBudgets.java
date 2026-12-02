package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/// Tracks resource budgets for one connection.
@NullMarked
public final class ConnectionBudgets {
    static final Resource[] SHARED = {
        Resource.OUTGOING_REQUESTS,
        Resource.OUTGOING_BYTES,
        Resource.INCOMING_REQUESTS,
        Resource.INCOMING_BYTES,
        Resource.RESPONSE_BYTES,
        Resource.HANDLER_TASKS,
        Resource.PREPARATION_BYTES,
        Resource.FRAME_ASSEMBLY_BYTES,
        Resource.CONTROL_OUTPUT_BYTES,
        Resource.RESULT_EVENT_BYTES,
        Resource.TLS_PLAINTEXT_BYTES,
        Resource.TLS_CIPHERTEXT_BYTES,
        Resource.TLS_CONTROL_BYTES
    };

    private final OwnerBudgets ownerBudgets;

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This EnumMap is fully initialized in the constructor and never structurally mutated afterward.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Resource, Budget> budgets = new EnumMap<>(Resource.class);

    private final ObservationBudget observations;

    ConnectionBudgets(final OwnerBudgets owner, final ResourceLimits limits) {
        this.ownerBudgets = owner;
        for (final Resource resource : SHARED) {
            budgets.put(resource, budgetFor(resource, limits));
        }
        this.observations = new ObservationBudget(limits.perConnection().get(Resource.OBSERVATIONS));
    }

    private static Budget budgetFor(final Resource resource, final ResourceLimits limits) {
        return new Budget(resource, limits.perConnection().get(resource));
    }

    public boolean tryReserve(final Resource resource, final long amount) {
        final Budget connection = budget(resource);
        final boolean connAcquired = connection.tryAcquire(amount);
        final boolean ownerAcquired = connAcquired && ownerBudgets.tryReserve(resource, amount);
        if (connAcquired && !ownerAcquired) {
            connection.release(amount);
        }
        return ownerAcquired;
    }

    public void release(final Resource resource, final long amount) {
        ownerBudgets.release(resource, amount);
        budget(resource).release(amount);
    }

    public boolean tryReserveOwner(final Resource resource, final long amount) {
        return ownerBudgets.tryReserve(resource, amount);
    }

    public void releaseOwner(final Resource resource, final long amount) {
        ownerBudgets.release(resource, amount);
    }

    public ResourceUsage usage(final Resource resource) {
        return resource == Resource.OBSERVATIONS
                ? observations.usage()
                : budget(resource).usage();
    }

    private Budget budget(final Resource resource) {
        final Budget budget = budgets.get(resource);
        if (budget == null) {
            throw new IllegalArgumentException("연결 범위에 없는 종류: " + resource);
        }
        return budget;
    }

    public ObservationBudget observationBudget() {
        return observations;
    }

    public ObservationBudget ownerObservationBudget() {
        return ownerBudgets.observationBudget();
    }

    public OwnerBudgets owner() {
        return ownerBudgets;
    }
}
