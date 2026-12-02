package io.github.ppzxc.strand.conformance;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Fields {

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "Ordered frame fields for one frame are not shared across threads.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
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
