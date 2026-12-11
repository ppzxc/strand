package io.github.ppzxc.strand.test.conformance;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Shape {

    static final Shape EMPTY =
            new Shape(Collections.<String, FieldCheck>emptyMap(), Collections.<String, FieldCheck>emptyMap());

    private final Map<String, FieldCheck> required;
    private final Map<String, FieldCheck> optional;

    private Shape(final Map<String, FieldCheck> required, final Map<String, FieldCheck> optional) {
        this.required = required;
        this.optional = optional;
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    Shape require(final String name, final FieldCheck check) {
        final Map<String, FieldCheck> next = new LinkedHashMap<>(required);
        next.put(name, check);
        return new Shape(next, optional);
    }

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    Shape allow(final String name, final FieldCheck check) {
        final Map<String, FieldCheck> next = new LinkedHashMap<>(optional);
        next.put(name, check);
        return new Shape(required, next);
    }

    boolean declares(final String name) {
        return required.containsKey(name) || optional.containsKey(name);
    }

    FieldCheck checkOf(final String name) {
        final FieldCheck check = required.containsKey(name) ? required.get(name) : optional.get(name);
        if (check == null) {
            throw new IllegalArgumentException("선언되지 않은 필드: " + name);
        }
        return check;
    }

    Set<String> names() {
        final Set<String> all = new LinkedHashSet<>(required.keySet());
        all.addAll(optional.keySet());
        return Collections.unmodifiableSet(all);
    }

    Set<String> requiredNames() {
        return Collections.unmodifiableSet(required.keySet());
    }
}
