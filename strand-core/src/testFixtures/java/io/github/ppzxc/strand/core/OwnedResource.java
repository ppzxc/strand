package io.github.ppzxc.strand.core;

import java.io.Closeable;
import java.io.IOException;
import java.util.Objects;

public final class OwnedResource<T extends AutoCloseable> implements Closeable {

    private final T owned;
    private final CloseOperation<T> closeOperation;
    private boolean transferred;

    @FunctionalInterface
    public interface CloseOperation<T> {
        void close(T resource) throws IOException;
    }

    private OwnedResource(final T owned, final CloseOperation<T> closeOperation) {
        this.owned = Objects.requireNonNull(owned, "owned");
        this.closeOperation = Objects.requireNonNull(closeOperation, "closeOperation");
    }

    public static <T extends Closeable> OwnedResource<T> own(final T resource) {
        return new OwnedResource<>(resource, Closeable::close);
    }

    public static <T extends AutoCloseable> OwnedResource<T> own(
            final T resource, final CloseOperation<T> closeOperation) {
        return new OwnedResource<>(resource, closeOperation);
    }

    public T resource() {
        return owned;
    }

    public T transfer() {
        if (transferred) {
            throw new IllegalStateException("Resource ownership was already transferred or closed");
        }
        transferred = true;
        return owned;
    }

    @Override
    public void close() throws IOException {
        if (!transferred) {
            transferred = true;
            closeOperation.close(owned);
        }
    }
}
