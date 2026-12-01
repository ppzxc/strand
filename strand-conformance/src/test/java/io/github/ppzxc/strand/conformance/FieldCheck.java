package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import java.math.BigInteger;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
@FunctionalInterface
interface FieldCheck {

    FieldCheck DEFERRED = (c, path, element) -> {};

    void check(Check check, String path, JsonElement element);

    static FieldCheck range(final long min, final long max) {
        return (c, path, element) -> c.range(path, element, min, max);
    }

    static FieldCheck decimal(final BigInteger min, final BigInteger max) {
        return (c, path, element) -> c.decimal(path, element, min, max);
    }

    static FieldCheck named(final List<String> names, final long reservedMax) {
        return (c, path, element) -> c.named(path, element, names, reservedMax);
    }

    static FieldCheck oneOf(final List<String> allowed) {
        return (c, path, element) -> c.oneOf(path, element, allowed);
    }

    static FieldCheck flags(final List<String> allowed) {
        return (c, path, element) -> c.flags(path, element, allowed);
    }

    static FieldCheck object(final Shape shape) {
        return (c, path, element) -> c.object(path, element, shape);
    }
}
