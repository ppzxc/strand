package io.github.ppzxc.strand.api;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings({"PMD.PublicMemberInNonPublicType", "PMD.TooManyMethods"})
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Public nested builders inherit these fluent methods from this package-private base type.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.TooManyMethods",
        reason =
                "The shared package-private base keeps the resource-limit builder methods and validation in one fluent API.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
abstract class LimitBuilder<B extends LimitBuilder<B>> {
    static final long UNCONFIGURED = Long.MIN_VALUE;

    final Map<Resource, Long> values;

    LimitBuilder() {
        values = new EnumMap<>(Resource.class);
    }

    abstract B self();

    private void put(final Resource resource, final long value) {
        if (value <= 0) {
            throw new IllegalArgumentException(resource + " must be positive");
        }
        values.put(resource, value);
    }

    private void putTls(final Resource resource, final long value) {
        if (value < 0) {
            throw new IllegalArgumentException(resource + " must not be negative");
        }
        values.put(resource, value);
    }

    @CanIgnoreReturnValue
    public B outgoingRequests(final long count, final long bytes) {
        put(Resource.OUTGOING_REQUESTS, count);
        put(Resource.OUTGOING_BYTES, bytes);
        return self();
    }

    @CanIgnoreReturnValue
    public B incomingRequests(final long count, final long bytes) {
        put(Resource.INCOMING_REQUESTS, count);
        put(Resource.INCOMING_BYTES, bytes);
        return self();
    }

    @CanIgnoreReturnValue
    public B responseBytes(final long bytes) {
        put(Resource.RESPONSE_BYTES, bytes);
        return self();
    }

    @CanIgnoreReturnValue
    public B handlerTasks(final long count) {
        put(Resource.HANDLER_TASKS, count);
        return self();
    }

    @CanIgnoreReturnValue
    public B observations(final long count) {
        put(Resource.OBSERVATIONS, count);
        return self();
    }

    @CanIgnoreReturnValue
    public B preparationBytes(final long bytes) {
        put(Resource.PREPARATION_BYTES, bytes);
        return self();
    }

    @CanIgnoreReturnValue
    public B progressBytes(
            final long frame,
            final long control,
            final long result,
            final long plain,
            final long cipher,
            final long tlsControl) {
        if (frame < 20 || control < 32) {
            throw new IllegalArgumentException("progress space cannot hold a minimal Strand frame");
        }
        put(Resource.FRAME_ASSEMBLY_BYTES, frame);
        put(Resource.CONTROL_OUTPUT_BYTES, control);
        put(Resource.RESULT_EVENT_BYTES, result);
        putTls(Resource.TLS_PLAINTEXT_BYTES, plain);
        putTls(Resource.TLS_CIPHERTEXT_BYTES, cipher);
        putTls(Resource.TLS_CONTROL_BYTES, tlsControl);
        return self();
    }

    final long[] finish(final int expected) {
        if (values.size() != expected) {
            throw new IllegalStateException("all limits must be configured");
        }
        final long[] result = new long[Resource.values().length];
        Arrays.fill(result, UNCONFIGURED);
        for (final Map.Entry<Resource, Long> entry : values.entrySet()) {
            result[entry.getKey().slot()] = entry.getValue();
        }
        return result;
    }

    final void set(final Resource resource, final long value) {
        put(resource, value);
    }
}
