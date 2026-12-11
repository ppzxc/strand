package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ConformanceVector {

    private final String identifier;
    private final String summary;
    private final List<String> requirementIds;
    private final JsonObject setupJson;
    private final List<JsonObject> stepJson;

    ConformanceVector(
            final String vectorId,
            final String description,
            final List<String> requirements,
            final JsonObject setup,
            final List<JsonObject> steps) {
        this.identifier = vectorId;
        this.summary = description;
        this.requirementIds = frozen(requirements, UnaryOperator.<String>identity());
        this.setupJson = setup.deepCopy();
        this.stepJson = frozen(steps, JsonObject::deepCopy);
    }

    private static <T> List<T> frozen(final List<T> items, final UnaryOperator<T> copier) {
        final List<T> copy = new ArrayList<>(items.size());
        for (final T item : items) {
            copy.add(copier.apply(item));
        }
        return Collections.unmodifiableList(copy);
    }

    @SuppressWarnings("PMD.ShortMethodName")
    String id() {
        return identifier;
    }

    String description() {
        return summary;
    }

    List<String> requirements() {
        return requirementIds;
    }

    JsonObject setup() {
        return setupJson.deepCopy();
    }

    List<JsonObject> steps() {
        return stepJson;
    }
}
