package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.github.ppzxc.strand.nio.internal.ConnectionBudgets;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings({"PMD.LoosePackageCoupling", "PMD.PublicMemberInNonPublicType"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO facade code intentionally depends on its private internal implementation package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Public fluent methods must be inherited from this package-private base by public builder types.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
abstract class CommonSettings<B extends CommonSettings<B>> extends CommonChannelSettings<B> {

    static final long QUEUE_DEFAULT = WriteQueueLimit.DEFAULT_LIMIT;

    static final Duration FINISH_DEFAULT = Duration.ofSeconds(5);

    @Nullable
    Executor executorValue;

    @Nullable
    ResourceLimits limits;

    @Nullable
    Duration prepareDeadline;

    @Nullable
    Duration gracePeriod;

    @Nullable
    Duration shutdownLimit;

    long queueLimit;
    Duration finishLimit;

    CommonSettings() {
        super();
        queueLimit = QUEUE_DEFAULT;
        finishLimit = FINISH_DEFAULT;
    }

    @CanIgnoreReturnValue
    public B executor(final Executor value) {
        this.executorValue = Objects.requireNonNull(value, "executor");
        return self();
    }

    @CanIgnoreReturnValue
    public B resourceLimits(final ResourceLimits value) {
        this.limits = Objects.requireNonNull(value, "resourceLimits");
        return self();
    }

    @CanIgnoreReturnValue
    public B preparationDeadline(final Duration value) {
        this.prepareDeadline = Objects.requireNonNull(value, "preparationDeadline");
        return self();
    }

    @CanIgnoreReturnValue
    public B shutdownGrace(final Duration value) {
        this.gracePeriod = Objects.requireNonNull(value, "shutdownGrace");
        return self();
    }

    @CanIgnoreReturnValue
    public B shutdownDeadline(final Duration value) {
        this.shutdownLimit = Objects.requireNonNull(value, "shutdownDeadline");
        return self();
    }

    @CanIgnoreReturnValue
    public B writeQueueBytes(final long value) {
        this.queueLimit = value;
        return self();
    }

    @CanIgnoreReturnValue
    public B closeFinishDeadline(final Duration value) {
        this.finishLimit = Objects.requireNonNull(value, "closeFinishDeadline");
        return self();
    }

    abstract void collectMissing(List<String> missing);

    final Common validate() {
        final List<String> missing = SettingsChecks.missing(this);
        if (!missing.isEmpty()) {
            throw new IllegalStateException("필수 설정이 없다: " + missing);
        }
        return SettingsChecks.snapshot(this).materialize();
    }

    static class CommonExecutor {
        final Executor executor;

        CommonExecutor(final Executor executor) {
            this.executor = executor;
        }

        void execute(final Runnable task) {
            executor.execute(task);
        }
    }

    static final class Common extends CommonExecutor {
        final ResourceLimits limits;
        final OwnerBudgets owner;
        final ProgressSpace space;
        final NioSecurity security;
        final long preparationNanos;
        final long closeFinishNanos;
        final long writeQueueBytes;
        final long maxFrameSize;
        final long incomingRequests;
        final Duration shutdownGrace;
        final Duration shutdownDeadline;
        final LongSupplier nanoClock;
        final long idleIntervalMs;
        final long ackTimeoutMs;
        final PassageWrapping.@Nullable Wrapper passageWrapper;

        private Common(
                final Executor executor,
                final ResourceLimits limits,
                final OwnerBudgets owner,
                final ProgressSpace space,
                final NioSecurity security,
                final long preparationNanos,
                final long closeFinishNanos,
                final long writeQueueBytes,
                final long maxFrameSize,
                final long incomingRequests,
                final Duration shutdownGrace,
                final Duration shutdownDeadline,
                final LongSupplier nanoClock,
                final long idleIntervalMs,
                final long ackTimeoutMs,
                final PassageWrapping.@Nullable Wrapper passageWrapper) {
            super(executor);
            this.limits = limits;
            this.owner = owner;
            this.space = space;
            this.security = security;
            this.preparationNanos = preparationNanos;
            this.closeFinishNanos = closeFinishNanos;
            this.writeQueueBytes = writeQueueBytes;
            this.maxFrameSize = maxFrameSize;
            this.incomingRequests = incomingRequests;
            this.shutdownGrace = shutdownGrace;
            this.shutdownDeadline = shutdownDeadline;
            this.nanoClock = nanoClock;
            this.idleIntervalMs = idleIntervalMs;
            this.ackTimeoutMs = ackTimeoutMs;
            this.passageWrapper = passageWrapper;
        }

        static final class Checked {
            final Executor executor;
            final ResourceLimits limits;
            final OwnerBudgets owner;
            final ProgressSpace space;
            final NioSecurity security;
            final Duration shutdownGrace;
            final Duration shutdownDeadline;
            final LongSupplier nanoClock;
            final SettingsChecks.DirectNumbers numbers;
            PassageWrapping.@Nullable Wrapper passageWrapper;

            Checked(
                    final Executor executor,
                    final ResourceLimits limits,
                    final OwnerBudgets owner,
                    final ProgressSpace space,
                    final NioSecurity security,
                    final Duration shutdownGrace,
                    final Duration shutdownDeadline,
                    final LongSupplier nanoClock,
                    final SettingsChecks.DirectNumbers numbers) {
                this.executor = executor;
                this.limits = limits;
                this.owner = owner;
                this.space = space;
                this.security = security;
                this.shutdownGrace = shutdownGrace;
                this.shutdownDeadline = shutdownDeadline;
                this.nanoClock = nanoClock;
                this.numbers = numbers;
            }

            void useWrapper(final PassageWrapping.@Nullable Wrapper wrapper) {
                this.passageWrapper = wrapper;
            }

            Common materialize() {
                return new Common(
                        executor,
                        limits,
                        owner,
                        space,
                        security,
                        numbers.preparationNanos,
                        numbers.closeFinishNanos,
                        numbers.writeQueueBytes,
                        numbers.maxFrameSize,
                        numbers.incomingRequests,
                        shutdownGrace,
                        shutdownDeadline,
                        nanoClock,
                        numbers.idleIntervalMs,
                        numbers.ackTimeoutMs,
                        passageWrapper);
            }
        }

        EndpointConfig endpointConfig() {
            return EndpointConfig.defaults()
                    .maxFrameSize(maxFrameSize)
                    .maxConcurrentStreams(incomingRequests)
                    .idleIntervalMs(idleIntervalMs)
                    .ackTimeoutMs(ackTimeoutMs);
        }

        long deadlineAt(final long now) {
            return Saturating.add(now, preparationNanos);
        }

        long nanoTime() {
            return nanoClock.getAsLong();
        }

        long shutdownDeadlineNanos() {
            return shutdownDeadline.toNanos();
        }

        ConnectionBudgets newConnectionBudgets() {
            return owner.newConnection(limits);
        }

        ResourceUsage resourceUsage(final Resource resource) {
            return owner.usage(resource);
        }

        @Nullable
        SSLContext tlsContext() {
            return security.tlsContext();
        }

        void configureClient(
                final ConnectionParams params,
                final ConnectAttemptState attempt,
                final PreparationBytes preparationBytes,
                final CompletableFuture<@Nullable Void> released) {
            params.configureClient(attempt, passageWrapper, preparationBytes, released, shutdownDeadline.toNanos());
        }

        void configureServer(final ConnectionParams params, final @Nullable UnreleasedHandlers unreleased) {
            params.configureServer(unreleased, passageWrapper);
        }

        OwnerShutdown newOwnerShutdown(final @Nullable UnreleasedHandlers unreleased) {
            return new OwnerShutdown(
                    executor,
                    owner,
                    unreleased,
                    shutdownGrace.toNanos(),
                    shutdownDeadline.toNanos(),
                    nanoClock,
                    owner.newObservationBudget(),
                    owner.observationBudget());
        }
    }
}
