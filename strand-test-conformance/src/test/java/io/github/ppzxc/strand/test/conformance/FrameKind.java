package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonObject;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntPredicate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class FrameKind {
    final String name;

    final @Nullable IntPredicate onWire;

    final Shape shape;
    final Function<JsonObject, Fields> expectedFields;
    final @Nullable Function<JsonObject, byte[]> encoder;
    final BiFunction<DecodedFrame, Boolean, Fields> decoder;

    FrameKind(
            final String name,
            final @Nullable IntPredicate onWire,
            final Shape shape,
            final Function<JsonObject, Fields> expected,
            final @Nullable Function<JsonObject, byte[]> encoder,
            final BiFunction<DecodedFrame, Boolean, Fields> decoder) {
        this.name = name;
        this.onWire = onWire;
        this.shape = shape;
        this.expectedFields = expected;
        this.encoder = encoder;
        this.decoder = decoder;
    }
}
