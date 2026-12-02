package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Frame indexing reads ControlledPassage frames from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class Fixtures {

    static final long TIMEOUT_MS = 5000L;

    static final int APPLICATION_TYPE = 256;

    static final int PING_TYPE = 2;

    static final int CLOSE_TYPE = 3;

    static final int STATUS_OK = 0;

    static final int UNAVAILABLE = 14;

    static final int CLOSE_FRAME_BYTES = 32;

    private Fixtures() {}

    static byte[] payload(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static <T> T await(final Result<T> result) {
        return await(result.toCompletionStage(WirePeer.HANDLERS).toCompletableFuture());
    }

    static <T> T await(final Future<T> future) {
        return await(future, TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    static <T> T await(final Future<T> future, final long timeout, final TimeUnit unit) {
        try {
            return future.get(timeout, unit);
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("future wait was interrupted", failure);
        } catch (final ExecutionException | TimeoutException failure) {
            throw new AssertionError("future did not complete successfully", failure);
        }
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The frame index is local to parsing one captured passage on the test thread.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<Long, Integer> requestTypeByStream(
            final List<ControlledPassage.Frame> frames, final boolean sentByClient) {
        final Map<Long, Integer> typeByStream = new HashMap<>();
        for (final ControlledPassage.Frame frame : frames) {
            final boolean oddStream = (frame.streamId() & 1) == 1;
            if (frame.type() >= APPLICATION_TYPE && oddStream == sentByClient) {
                typeByStream.put(frame.streamId(), frame.type());
            }
        }
        return typeByStream;
    }

    static void awaitUntil(final BooleanSupplier condition, final String failure) {
        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError(failure);
            }
            LockSupport.parkNanos(TimeUnit.MICROSECONDS.toNanos(200));
        }
    }
}
