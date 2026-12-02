package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;

/// Tracks resource budgets shared by a Netty owner.
@NullMarked
public final class OwnerBudgets {
    private static final Resource[] OWNER_ONLY = {
        Resource.PREPARING_CONNECTIONS,
        Resource.TOTAL_CONNECTIONS,
        Resource.RESOLVE_TASKS,
        Resource.AUTHENTICATION_TASKS,
        Resource.FACTORY_TASKS
    };

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "This EnumMap is fully initialized in the constructor and never structurally mutated afterward.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Resource, Budget> budgets = new EnumMap<>(Resource.class);

    private final ObservationBudget observations;
    private final long observationLimit;
    private final AtomicReference<Runnable> releaseObserver = new AtomicReference<>(() -> {});

    public OwnerBudgets(final ResourceLimits limits) {
        for (final Resource resource : ConnectionBudgets.SHARED) {
            budgets.put(resource, ownerBudget(resource, limits));
        }
        for (final Resource resource : OWNER_ONLY) {
            budgets.put(resource, ownerBudget(resource, limits));
        }
        this.observationLimit = limits.perOwner().get(Resource.OBSERVATIONS);
        this.observations = new ObservationBudget(observationLimit);
    }

    private static Budget ownerBudget(final Resource resource, final ResourceLimits limits) {
        return new Budget(resource, limits.perOwner().get(resource));
    }

    public ConnectionBudgets newConnection(final ResourceLimits limits) {
        return new ConnectionBudgets(this, limits);
    }

    public ObservationBudget observationBudget() {
        return observations;
    }

    public ObservationBudget newObservationBudget() {
        return new ObservationBudget(observationLimit);
    }

    public boolean tryReserve(final Resource resource, final long amount) {
        return budget(resource).tryAcquire(amount);
    }

    public void release(final Resource resource, final long amount) {
        budget(resource).release(amount);
        Objects.requireNonNull(releaseObserver.get()).run();
    }

    public void onRelease(final Runnable observer) {
        releaseObserver.set(Objects.requireNonNull(observer));
    }

    public long current(final Resource resource) {
        return usage(resource).current();
    }

    public ResourceUsage usage(final Resource resource) {
        return resource == Resource.OBSERVATIONS
                ? observations.usage()
                : budget(resource).usage();
    }

    Budget budget(final Resource resource) {
        final Budget budget = budgets.get(resource);
        if (budget == null) {
            throw new IllegalArgumentException("소유 객체 범위에 없는 종류: " + resource);
        }
        return budget;
    }
}
