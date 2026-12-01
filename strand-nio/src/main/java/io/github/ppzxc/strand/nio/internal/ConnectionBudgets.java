package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/** Tracks resource usage against per-connection limits. */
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
            reason = "The EnumMap is populated during construction and only read after safe publication.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Resource, Budget> budgets = new EnumMap<>(Resource.class);

    private final ObservationBudget observations;

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason = "Each resource needs its own Budget object in this immutable connection snapshot.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    ConnectionBudgets(final OwnerBudgets owner, final ResourceLimits limits) {
        this.ownerBudgets = owner;
        for (final Resource resource : SHARED) {
            budgets.put(resource, new Budget(resource, limits.perConnection().get(resource)));
        }
        this.observations = new ObservationBudget(limits.perConnection().get(Resource.OBSERVATIONS));
    }

    public boolean tryReserve(final Resource resource, final long amount) {
        final Budget connectionBudget = budget(resource);
        final boolean connAcquired = connectionBudget.tryAcquire(amount);
        final boolean ownerAcquired = connAcquired && ownerBudgets.tryReserve(resource, amount);
        if (connAcquired && !ownerAcquired) {
            connectionBudget.release(amount);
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
