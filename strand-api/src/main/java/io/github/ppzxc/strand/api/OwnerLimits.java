package io.github.ppzxc.strand.api;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class OwnerLimits {
    private final long[] values;

    private OwnerLimits(final long... values) {
        this.values = values;
    }

    public long get(final Resource resource) {
        final long value = values[resource.slot()];
        if (value == LimitBuilder.UNCONFIGURED) {
            throw new IllegalArgumentException("resource is not owner-scoped");
        }
        return value;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder extends LimitBuilder<Builder> {
        @Override
        Builder self() {
            return this;
        }

        @CanIgnoreReturnValue
        public Builder preparingConnections(final long count) {
            set(Resource.PREPARING_CONNECTIONS, count);
            return this;
        }

        @CanIgnoreReturnValue
        public Builder totalConnections(final long count) {
            set(Resource.TOTAL_CONNECTIONS, count);
            return this;
        }

        @CanIgnoreReturnValue
        public Builder preparationTasks(final long resolve, final long authentication, final long factory) {
            set(Resource.RESOLVE_TASKS, resolve);
            set(Resource.AUTHENTICATION_TASKS, authentication);
            set(Resource.FACTORY_TASKS, factory);
            return this;
        }

        public OwnerLimits build() {
            return new OwnerLimits(finish(19));
        }
    }
}
