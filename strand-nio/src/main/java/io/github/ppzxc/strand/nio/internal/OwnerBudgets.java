package io.github.ppzxc.strand.nio.internal;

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

/** Tracks resource limits shared by one NIO endpoint and its connections. */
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
            reason = "The EnumMap is populated during construction and only read after safe publication.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private final Map<Resource, Budget> budgets = new EnumMap<>(Resource.class);

    private final ObservationBudget observations;
    private final long observationLimit;
    private final AtomicReference<Runnable> releaseObserver = new AtomicReference<>(() -> {});

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason = "Each resource needs its own Budget object in this immutable owner snapshot.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public OwnerBudgets(final ResourceLimits limits) {
        for (final Resource resource : ConnectionBudgets.SHARED) {
            budgets.put(resource, new Budget(resource, limits.perOwner().get(resource)));
        }
        for (final Resource resource : OWNER_ONLY) {
            budgets.put(resource, new Budget(resource, limits.perOwner().get(resource)));
        }
        this.observationLimit = limits.perOwner().get(Resource.OBSERVATIONS);
        this.observations = new ObservationBudget(observationLimit);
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
        this.releaseObserver.set(Objects.requireNonNull(observer));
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
