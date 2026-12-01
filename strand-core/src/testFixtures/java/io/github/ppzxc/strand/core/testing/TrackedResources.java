package io.github.ppzxc.strand.core.testing;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Tracks test-owned resources and closes them in reverse registration order.
@NullMarked
public final class TrackedResources implements AutoCloseable {

    private final List<AutoCloseable> resources = new CopyOnWriteArrayList<>();

    @CanIgnoreReturnValue
    public <T extends AutoCloseable> T track(final T resource) {
        resources.add(resource);
        return resource;
    }

    @Override
    public void close() throws IOException {
        final List<AutoCloseable> closing = new ArrayList<>(resources);
        resources.clear();
        Throwable failure = null;
        for (int index = closing.size() - 1; index >= 0; index--) {
            failure = closeResource(closing.get(index), failure);
        }
        if (failure != null) {
            throw asIoException(failure);
        }
    }

    @SuppressFBWarnings(
            value = "THROWS_METHOD_THROWS_RUNTIMEEXCEPTION",
            justification = "Cleanup propagates the original unchecked failure after closing every tracked resource.")
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_RUNTIMEEXCEPTION",
            reason =
                    "Cleanup preserves RuntimeException and Error identity after closing all resources; wrapping changes failure semantics.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static IOException asIoException(final Throwable failure) {
        final IOException ioException;
        if (failure instanceof IOException) {
            ioException = (IOException) failure;
        } else if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        } else if (failure instanceof Error) {
            throw (Error) failure;
        } else {
            ioException = new IOException("Failed to close tracked test resources", failure);
        }
        return ioException;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Aggregate close failures like try-with-resources so every registered test resource closes.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static @Nullable Throwable closeResource(final AutoCloseable resource, final @Nullable Throwable failure) {
        Throwable combined = failure;
        try {
            resource.close();
        } catch (final Throwable throwable) {
            if (combined == null) {
                combined = throwable;
            } else if (!combined.equals(throwable)) {
                combined.addSuppressed(throwable);
            }
        }
        return combined;
    }
}
