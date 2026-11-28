package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;

final class ConformanceVector {

    private final String id;
    private final String description;
    private final List<String> requirements;
    private final JsonObject setup;
    private final List<JsonObject> steps;

    ConformanceVector(
            final String id,
            final String description,
            final List<String> requirements,
            final JsonObject setup,
            final List<JsonObject> steps) {
        this.id = id;
        this.description = description;
        this.requirements = frozen(requirements, UnaryOperator.<String>identity());
        this.setup = setup.deepCopy();
        this.steps = frozen(steps, JsonObject::deepCopy);
    }

    private static <T> List<T> frozen(final List<T> items, final UnaryOperator<T> copier) {
        final List<T> copy = new ArrayList<>(items.size());
        for (final T item : items) {
            copy.add(copier.apply(item));
        }
        return Collections.unmodifiableList(copy);
    }

    String id() {
        return id;
    }

    String description() {
        return description;
    }

    List<String> requirements() {
        return requirements;
    }

    JsonObject setup() {
        return setup.deepCopy();
    }

    List<JsonObject> steps() {
        return steps;
    }
}
