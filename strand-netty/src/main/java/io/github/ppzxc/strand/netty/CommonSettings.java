package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.WriteQueueLimit;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.github.ppzxc.strand.netty.internal.TlsEngines;
import io.github.ppzxc.strand.netty.internal.TlsSizes;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.EventLoopGroup;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
abstract class CommonSettings<B extends CommonSettings<B>> {
    static final long DEFAULT_WRITE_QUEUE_BYTES = WriteQueueLimit.DEFAULT_ABSOLUTE_LIMIT;

    static final Duration DEFAULT_CLOSE_FINISH_DEADLINE = Duration.ofSeconds(5);

    private @Nullable EventLoopGroup eventLoopGroup;
    private @Nullable Executor executor;
    private @Nullable ResourceLimits limits;
    private @Nullable Duration preparationDeadline;
    private @Nullable Duration shutdownGrace;
    private @Nullable Duration shutdownDeadline;
    private long writeQueueBytes = DEFAULT_WRITE_QUEUE_BYTES;
    private Duration closeFinishDeadline = DEFAULT_CLOSE_FINISH_DEADLINE;
    private @Nullable NettySecurity security;
    private long maxFrameSize = EndpointConfig.DEFAULT_MAX_FRAME_SIZE;
    private Duration idlePingInterval = Duration.ofMillis(EndpointConfig.DEFAULT_IDLE_INTERVAL_MS);
    private Duration ackTimeout = Duration.ofMillis(EndpointConfig.DEFAULT_ACK_TIMEOUT_MS);
    private final LongSupplier nanoClock = System::nanoTime;
    private ByteBufAllocator allocator = ByteBufAllocator.DEFAULT;

    abstract B self();

    public B eventLoopGroup(final EventLoopGroup value) {
        this.eventLoopGroup = Objects.requireNonNull(value, "eventLoopGroup");
        return self();
    }

    public B executor(final Executor value) {
        this.executor = Objects.requireNonNull(value, "executor");
        return self();
    }

    public B resourceLimits(final ResourceLimits value) {
        this.limits = Objects.requireNonNull(value, "resourceLimits");
        return self();
    }

    public B preparationDeadline(final Duration value) {
        this.preparationDeadline = Objects.requireNonNull(value, "preparationDeadline");
        return self();
    }

    public B shutdownGrace(final Duration value) {
        this.shutdownGrace = Objects.requireNonNull(value, "shutdownGrace");
        return self();
    }

    public B shutdownDeadline(final Duration value) {
        this.shutdownDeadline = Objects.requireNonNull(value, "shutdownDeadline");
        return self();
    }

    public B writeQueueBytes(final long value) {
        this.writeQueueBytes = value;
        return self();
    }

    public B closeFinishDeadline(final Duration value) {
        this.closeFinishDeadline = Objects.requireNonNull(value, "closeFinishDeadline");
        return self();
    }

    public B security(final NettySecurity value) {
        this.security = Objects.requireNonNull(value, "security");
        return self();
    }

    public B maxFrameSize(final long value) {
        this.maxFrameSize = value;
        return self();
    }

    public B idlePingInterval(final Duration value) {
        this.idlePingInterval = Objects.requireNonNull(value, "idlePingInterval");
        return self();
    }

    public B ackTimeout(final Duration value) {
        this.ackTimeout = Objects.requireNonNull(value, "ackTimeout");
        return self();
    }

    B allocator(final ByteBufAllocator value) {
        this.allocator = Objects.requireNonNull(value);
        return self();
    }

    abstract void collectMissing(List<String> missing);

    final Common validate() {
        final List<String> missing = new ArrayList<>();
        if (eventLoopGroup == null) {
            missing.add("eventLoopGroup");
        }
        if (executor == null) {
            missing.add("executor");
        }
        if (limits == null) {
            missing.add("resourceLimits");
        }
        if (preparationDeadline == null) {
            missing.add("preparationDeadline");
        }
        if (shutdownGrace == null) {
            missing.add("shutdownGrace");
        }
        if (shutdownDeadline == null) {
            missing.add("shutdownDeadline");
        }
        if (security == null) {
            missing.add("security");
        }
        collectMissing(missing);
        if (!missing.isEmpty()) {
            throw new IllegalStateException("필수 설정이 없다: " + missing);
        }
        final EventLoopGroup group = Objects.requireNonNull(eventLoopGroup);
        final Executor appExecutor = Objects.requireNonNull(executor);
        final ResourceLimits resourceLimits = Objects.requireNonNull(limits);
        final long preparationNanos = positiveNanos("preparationDeadline", Objects.requireNonNull(preparationDeadline));
        final Duration grace = Objects.requireNonNull(shutdownGrace);
        if (grace.isNegative()) {
            throw new IllegalArgumentException("shutdownGrace는 0 이상이어야 한다: " + grace);
        }
        final Duration deadline = Objects.requireNonNull(shutdownDeadline);
        positiveNanos("shutdownDeadline", deadline);
        if (deadline.compareTo(grace) <= 0) {
            throw new IllegalArgumentException("shutdownDeadline은 shutdownGrace보다 커야 한다");
        }
        if (writeQueueBytes < EndpointConfig.MAX_FRAME_SIZE_LOWER_LIMIT) {
            throw new IllegalArgumentException(
                    "writeQueueBytes는 " + EndpointConfig.MAX_FRAME_SIZE_LOWER_LIMIT + " 이상이어야 한다: " + writeQueueBytes);
        }
        final long closeFinishNanos = positiveNanos("closeFinishDeadline", closeFinishDeadline);
        EndpointConfig.validateMaxFrameSize(maxFrameSize);
        final long idleIntervalMs =
                coreMillis("idlePingInterval", idlePingInterval, EndpointConfig::isValidIdleIntervalMs);
        final long ackTimeoutMs = coreMillis("ackTimeout", ackTimeout, EndpointConfig::isPositiveTimeoutMs);
        final NettySecurity channelSecurity = Objects.requireNonNull(security);
        TlsSizes tlsSizes = null;
        if (channelSecurity.tlsContext() != null) {
            if (!TlsEngines.alpnSupported()) {
                throw new IllegalStateException("이 런타임은 ALPN을 지원하지 않아 strand over TCP의 TLS를 쓸 수 없다");
            }
            tlsSizes = TlsSizes.of(Objects.requireNonNull(channelSecurity.tlsContext()));
        }
        final long outgoing = resourceLimits.perConnection().get(Resource.OUTGOING_REQUESTS);
        final long incoming = resourceLimits.perConnection().get(Resource.INCOMING_REQUESTS);
        final ProgressSpace space = ProgressSpace.derive(outgoing, incoming, maxFrameSize, tlsSizes);
        space.require(resourceLimits);
        SerialExecutor.requireNotDirect(appExecutor);
        return new Common(
                group,
                appExecutor,
                resourceLimits,
                new OwnerBudgets(resourceLimits),
                space,
                channelSecurity,
                preparationNanos,
                closeFinishNanos,
                writeQueueBytes,
                maxFrameSize,
                incoming,
                grace,
                deadline,
                nanoClock,
                allocator,
                tlsSizes,
                idleIntervalMs,
                ackTimeoutMs);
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
        final EventLoopGroup group;
        final Executor executor;
        final ResourceLimits limits;
        final OwnerBudgets owner;
        final ProgressSpace space;
        final NettySecurity security;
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
        final ByteBufAllocator allocator;
        private final @Nullable TlsSizes tlsSizes;

        Common(
                final EventLoopGroup group,
                final Executor executor,
                final ResourceLimits limits,
                final OwnerBudgets owner,
                final ProgressSpace space,
                final NettySecurity security,
                final long preparationNanos,
                final long closeFinishNanos,
                final long writeQueueBytes,
                final long maxFrameSize,
                final long incomingRequests,
                final Duration shutdownGrace,
                final Duration shutdownDeadline,
                final LongSupplier nanoClock,
                final ByteBufAllocator allocator,
                final @Nullable TlsSizes tlsSizes,
                final long idleIntervalMs,
                final long ackTimeoutMs) {
            this.tlsSizes = tlsSizes;
            this.group = group;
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
            this.allocator = allocator;
        }

        EndpointConfig endpointConfig() {
            return EndpointConfig.defaults()
                    .maxFrameSize(maxFrameSize)
                    .maxConcurrentStreams(incomingRequests)
                    .idleIntervalMs(idleIntervalMs)
                    .ackTimeoutMs(ackTimeoutMs);
        }

        ConnectionParams.@Nullable Tls tls(final @Nullable String clientHost, final int clientPort) {
            final SSLContext context = security.tlsContext();
            return context == null
                    ? null
                    : new ConnectionParams.Tls(context, Objects.requireNonNull(tlsSizes), clientHost, clientPort);
        }

        long deadlineAt(final long now) {
            return Saturating.add(now, preparationNanos);
        }
    }
}
