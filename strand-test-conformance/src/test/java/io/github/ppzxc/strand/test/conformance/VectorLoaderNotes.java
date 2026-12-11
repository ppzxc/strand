package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorLoaderNotes {
    private VectorLoaderNotes() {}

    static JsonObject withoutHexSpaces(final JsonObject json) {
        final JsonObject copy = json.deepCopy();
        stripHexSpaces(copy);
        return copy;
    }

    static void stripHexSpaces(final JsonElement node) {
        if (node.isJsonObject()) {
            for (final Map.Entry<String, JsonElement> field :
                    node.getAsJsonObject().entrySet()) {
                if (Objects.equals(field.getKey(), "hex") && field.getValue().isJsonPrimitive()) {
                    field.setValue(hexWithoutSpaces(field.getValue()));
                } else {
                    stripHexSpaces(field.getValue());
                }
            }
        } else if (node.isJsonArray()) {
            node.getAsJsonArray().forEach(VectorLoaderNotes::stripHexSpaces);
        }
    }

    static JsonPrimitive hexWithoutSpaces(final JsonElement value) {
        return new JsonPrimitive(value.getAsString().replaceAll("\\s+", ""));
    }
}
