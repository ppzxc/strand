package io.github.ppzxc.strand.test.conformance;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Fields {

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    private final Map<String, String> pairs = new LinkedHashMap<>();

    @CanIgnoreReturnValue
    Fields with(final String name, final String value) {
        pairs.put(name, value);
        return this;
    }

    void putAll(final Fields other) {
        pairs.putAll(other.pairs);
    }

    Set<Map.Entry<String, String>> entrySet() {
        return pairs.entrySet();
    }
}
