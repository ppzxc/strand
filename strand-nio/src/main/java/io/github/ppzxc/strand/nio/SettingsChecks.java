package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.OwnerBudgets;
import io.github.ppzxc.strand.nio.internal.ProgressSpace;
import io.github.ppzxc.strand.nio.internal.SerialExecutor;
import io.github.ppzxc.strand.nio.internal.TlsEngines;
import io.github.ppzxc.strand.nio.internal.TlsSizes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
final class SettingsChecks {
    private SettingsChecks() {}

    static List<String> missing(final CommonSettings<?> settings) {
        final List<String> missing = new ArrayList<>();
        if (settings.executorValue == null) {
            missing.add("executor");
        }
        if (settings.limits == null) {
            missing.add("resourceLimits");
        }
        if (settings.prepareDeadline == null) {
            missing.add("preparationDeadline");
        }
        if (settings.gracePeriod == null) {
            missing.add("shutdownGrace");
        }
        if (settings.shutdownLimit == null) {
            missing.add("shutdownDeadline");
        }
        if (settings.securityValue == null) {
            missing.add("security");
        }
        settings.collectMissing(missing);
        return missing;
    }

    static CommonSettings.Common.Checked snapshot(final CommonSettings<?> settings) {
        final Executor appExecutor = Objects.requireNonNull(settings.executorValue);
        final ResourceLimits resourceLimits = Objects.requireNonNull(settings.limits);
        final long preparationNanos =
                positiveNanos("preparationDeadline", Objects.requireNonNull(settings.prepareDeadline));
        final Duration grace = Objects.requireNonNull(settings.gracePeriod);
        final Duration deadline = Objects.requireNonNull(settings.shutdownLimit);
        checkShutdown(grace, deadline);
        checkQueue(settings.queueLimit);
        final long closeFinishNanos = positiveNanos("closeFinishDeadline", settings.finishLimit);
        EndpointConfig.validateMaxFrameSize(settings.maxFrameSizeValue);
        final long idleIntervalMs =
                coreMillis("idlePingInterval", settings.pingInterval, EndpointConfig::isValidIdleIntervalMs);
        final long ackTimeoutMs =
                coreMillis("ackTimeout", settings.ackTimeoutValue, EndpointConfig::isPositiveTimeoutMs);
        final NioSecurity channelSecurity = Objects.requireNonNull(settings.securityValue);
        final TlsSizes tlsSizes = tlsSizes(channelSecurity);
        final long outgoing = resourceLimits.perConnection().get(Resource.OUTGOING_REQUESTS);
        final long incoming = resourceLimits.perConnection().get(Resource.INCOMING_REQUESTS);
        checkIncoming(incoming);
        final ProgressSpace space = ProgressSpace.derive(outgoing, incoming, settings.maxFrameSizeValue, tlsSizes);
        space.require(resourceLimits);
        SerialExecutor.requireNotDirect(appExecutor);
        final CommonSettings.Common.Checked checked = direct(
                guard(appExecutor),
                resourceLimits,
                new OwnerBudgets(resourceLimits),
                space,
                channelSecurity,
                new DirectNumbers(
                        preparationNanos,
                        closeFinishNanos,
                        settings.queueLimit,
                        settings.maxFrameSizeValue,
                        incoming,
                        idleIntervalMs,
                        ackTimeoutMs),
                grace,
                deadline,
                settings.nanoClockSource);
        checked.useWrapper(settings.wrapper);
        return checked;
    }

    static CommonSettings.Common.Checked direct(
            final Executor executor,
            final ResourceLimits limits,
            final OwnerBudgets owner,
            final ProgressSpace space,
            final NioSecurity security,
            final DirectNumbers numbers,
            final Duration shutdownGrace,
            final Duration shutdownDeadline,
            final LongSupplier nanoClock) {
        return new CommonSettings.Common.Checked(
                executor, limits, owner, space, security, shutdownGrace, shutdownDeadline, nanoClock, numbers);
    }

    static final class DirectNumbers {
        final long preparationNanos;
        final long closeFinishNanos;
        final long writeQueueBytes;
        final long maxFrameSize;
        final long incomingRequests;
        final long idleIntervalMs;
        final long ackTimeoutMs;

        DirectNumbers(
                final long preparationNanos,
                final long closeFinishNanos,
                final long writeQueueBytes,
                final long maxFrameSize,
                final long incomingRequests,
                final long idleIntervalMs,
                final long ackTimeoutMs) {
            this.preparationNanos = preparationNanos;
            this.closeFinishNanos = closeFinishNanos;
            this.writeQueueBytes = writeQueueBytes;
            this.maxFrameSize = maxFrameSize;
            this.incomingRequests = incomingRequests;
            this.idleIntervalMs = idleIntervalMs;
            this.ackTimeoutMs = ackTimeoutMs;
        }
    }

    private static void checkShutdown(final Duration grace, final Duration deadline) {
        if (grace.isNegative()) {
            throw new IllegalArgumentException("shutdownGrace는 0 이상이어야 한다: " + grace);
        }
        positiveNanos("shutdownDeadline", deadline);
        if (deadline.compareTo(grace) <= 0) {
            throw new IllegalArgumentException("shutdownDeadline은 shutdownGrace보다 커야 한다");
        }
    }

    private static void checkQueue(final long queueLimit) {
        if (queueLimit < EndpointConfig.MIN_FRAME_SIZE) {
            throw new IllegalArgumentException(
                    "writeQueueBytes는 " + EndpointConfig.MIN_FRAME_SIZE + " 이상이어야 한다: " + queueLimit);
        }
    }

    private static void checkIncoming(final long incoming) {
        if (!EndpointConfig.isUnsigned32(incoming)) {
            throw new IllegalArgumentException(
                    "per-connection INCOMING_REQUESTS는 0 이상 4294967295 이하여야 한다: " + incoming);
        }
    }

    private static @Nullable TlsSizes tlsSizes(final NioSecurity channelSecurity) {
        TlsSizes tlsSizes = null;
        if (channelSecurity.tlsContext() != null) {
            if (!TlsEngines.alpnSupported()) {
                throw new IllegalStateException("이 런타임은 ALPN을 지원하지 않아 strand over TCP의 TLS를 쓸 수 없다");
            }
            tlsSizes = TlsSizes.of(Objects.requireNonNull(channelSecurity.tlsContext()));
        }
        return tlsSizes;
    }

    private static Executor guard(final Executor appExecutor) {
        return task -> {
            final Thread caller = Thread.currentThread();
            final boolean[] submitting = {true};
            try {
                appExecutor.execute(() -> {
                    if (caller.equals(Thread.currentThread()) && submitting[0]) {
                        throw new RejectedExecutionException("실행기가 호출 스레드에서 작업을 실행했다");
                    }
                    task.run();
                });
            } finally {
                submitting[0] = false;
            }
        };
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
}
