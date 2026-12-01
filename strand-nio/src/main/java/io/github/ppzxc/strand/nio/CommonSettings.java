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
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import io.github.ppzxc.strand.nio.internal.TlsEngines;
import io.github.ppzxc.strand.nio.internal.TlsSizes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.LongPredicate;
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
abstract class CommonSettings<B extends CommonSettings<B>> {

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "This constant names the default write-queue limit and its byte unit.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final long QUEUE_DEFAULT = WriteQueueLimit.DEFAULT_LIMIT;

    @SuppressWarnings("PMD.LongVariable")
    @PolicyException(
            rule = "PMD.LongVariable",
            reason = "This constant names the default close-finish deadline and its purpose.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static final Duration FINISH_DEFAULT = Duration.ofSeconds(5);

    private @Nullable Executor executorValue;
    private @Nullable ResourceLimits limits;
    private @Nullable Duration prepareDeadline;
    private @Nullable Duration gracePeriod;
    private @Nullable Duration shutdownLimit;
    private long queueLimit;
    private Duration finishLimit;
    private @Nullable NioSecurity securityValue;
    private long maxFrameSizeValue;
    private Duration pingInterval;
    private Duration ackTimeoutValue;
    private LongSupplier nanoClockSource;
    private PassageWrapping.@Nullable Wrapper wrapper;

    CommonSettings() {
        queueLimit = QUEUE_DEFAULT;
        finishLimit = FINISH_DEFAULT;
        maxFrameSizeValue = EndpointConfig.DEFAULT_FRAME_SIZE;
        pingInterval = Duration.ofMillis(EndpointConfig.DEFAULT_IDLE_MS);
        ackTimeoutValue = Duration.ofMillis(EndpointConfig.DEFAULT_ACK_MS);
        nanoClockSource = System::nanoTime;
    }

    abstract B self();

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

    @CanIgnoreReturnValue
    public B security(final NioSecurity value) {
        this.securityValue = Objects.requireNonNull(value, "security");
        return self();
    }

    @CanIgnoreReturnValue
    public B maxFrameSize(final long value) {
        this.maxFrameSizeValue = value;
        return self();
    }

    @CanIgnoreReturnValue
    public B idlePingInterval(final Duration value) {
        this.pingInterval = Objects.requireNonNull(value, "idlePingInterval");
        return self();
    }

    @CanIgnoreReturnValue
    public B ackTimeout(final Duration value) {
        this.ackTimeoutValue = Objects.requireNonNull(value, "ackTimeout");
        return self();
    }

    @CanIgnoreReturnValue
    B passageWrapper(final PassageWrapping.Wrapper value) {
        this.wrapper = Objects.requireNonNull(value);
        return self();
    }

    @CanIgnoreReturnValue
    B nanoClock(final LongSupplier value) {
        this.nanoClockSource = Objects.requireNonNull(value);
        return self();
    }

    abstract void collectMissing(List<String> missing);

    final Common validate() {
        final List<String> missing = new ArrayList<>();
        if (executorValue == null) {
            missing.add("executor");
        }
        if (limits == null) {
            missing.add("resourceLimits");
        }
        if (prepareDeadline == null) {
            missing.add("preparationDeadline");
        }
        if (gracePeriod == null) {
            missing.add("shutdownGrace");
        }
        if (shutdownLimit == null) {
            missing.add("shutdownDeadline");
        }
        if (securityValue == null) {
            missing.add("security");
        }
        collectMissing(missing);
        if (!missing.isEmpty()) {
            throw new IllegalStateException("필수 설정이 없다: " + missing);
        }
        final Executor appExecutor = Objects.requireNonNull(executorValue);
        final ResourceLimits resourceLimits = Objects.requireNonNull(limits);
        final long preparationNanos = positiveNanos("preparationDeadline", Objects.requireNonNull(prepareDeadline));
        final Duration grace = Objects.requireNonNull(gracePeriod);
        if (grace.isNegative()) {
            throw new IllegalArgumentException("shutdownGrace는 0 이상이어야 한다: " + grace);
        }
        final Duration deadline = Objects.requireNonNull(shutdownLimit);
        positiveNanos("shutdownDeadline", deadline);
        if (deadline.compareTo(grace) <= 0) {
            throw new IllegalArgumentException("shutdownDeadline은 shutdownGrace보다 커야 한다");
        }
        if (queueLimit < EndpointConfig.MIN_FRAME_SIZE) {
            throw new IllegalArgumentException(
                    "writeQueueBytes는 " + EndpointConfig.MIN_FRAME_SIZE + " 이상이어야 한다: " + queueLimit);
        }
        final long closeFinishNanos = positiveNanos("closeFinishDeadline", finishLimit);

        EndpointConfig.validateMaxFrameSize(maxFrameSizeValue);
        final long idleIntervalMs = coreMillis("idlePingInterval", pingInterval, EndpointConfig::isValidIdleIntervalMs);
        final long ackTimeoutMs = coreMillis("ackTimeout", ackTimeoutValue, EndpointConfig::isPositiveTimeoutMs);
        final NioSecurity channelSecurity = Objects.requireNonNull(securityValue);
        TlsSizes tlsSizes = null;
        if (channelSecurity.tlsContext() != null) {
            if (!TlsEngines.alpnSupported()) {
                throw new IllegalStateException("이 런타임은 ALPN을 지원하지 않아 strand over TCP의 TLS를 쓸 수 없다");
            }
            tlsSizes = TlsSizes.of(Objects.requireNonNull(channelSecurity.tlsContext()));
        }
        final long outgoing = resourceLimits.perConnection().get(Resource.OUTGOING_REQUESTS);
        final long incoming = resourceLimits.perConnection().get(Resource.INCOMING_REQUESTS);
        final ProgressSpace space = ProgressSpace.derive(outgoing, incoming, maxFrameSizeValue, tlsSizes);
        space.require(resourceLimits);
        SerialExecutor.requireNotDirect(appExecutor);
        final Executor checkedExecutor = task -> {
            final Thread caller = Thread.currentThread();
            appExecutor.execute(() -> {
                if (caller.equals(Thread.currentThread())) {
                    throw new RejectedExecutionException("실행기가 호출 스레드에서 작업을 실행했다");
                }
                task.run();
            });
        };
        return new Common(
                checkedExecutor,
                resourceLimits,
                new OwnerBudgets(resourceLimits),
                space,
                channelSecurity,
                preparationNanos,
                closeFinishNanos,
                queueLimit,
                maxFrameSizeValue,
                incoming,
                grace,
                deadline,
                nanoClockSource,
                idleIntervalMs,
                ackTimeoutMs,
                wrapper);
    }

    private static long coreMillis(final String name, final Duration value, final LongPredicate inRange) {
        final long millis;
        try {
            if (value.toNanos() % 1_000_000 != 0) {
                throw new IllegalArgumentException(name + "은 밀리초 단위여야 한다: " + value);
            }
            millis = value.toMillis();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(name + "이 너무 크다: " + value, e);
        }
        if (!inRange.test(millis)) {
            throw new IllegalArgumentException(name + "이 범위를 벗어났다: " + value);
        }
        return millis;
    }

    private static long positiveNanos(final String name, final Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + "은 양수여야 한다: " + value);
        }
        try {
            return value.toNanos();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(name + "이 너무 크다: " + value, e);
        }
    }

    static final class Common {
        final Executor executor;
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

        Common(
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
            this.executor = executor;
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

        void execute(final Runnable task) {
            executor.execute(task);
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
            params.configureClientAttempt(
                    attempt, passageWrapper, preparationBytes, released, shutdownDeadline.toNanos());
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
