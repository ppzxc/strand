package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Steps {

    private Steps() {}

    static boolean endsConnection(final JsonObject step) {
        boolean endsConnection = StepKind.of(step).endsConnection();
        if (!endsConnection) {
            for (final JsonElement event : step.getAsJsonArray("events")) {
                final JsonElement name = event.getAsJsonObject().get("event");
                if (name != null && name.isJsonPrimitive() && Objects.equals(name.getAsString(), "closed")) {
                    endsConnection = true;
                    break;
                }
            }
        }
        return endsConnection;
    }

    static String normalizedHex(final String hex) {
        return Bytes.compactHex(hex).toLowerCase(Locale.ROOT);
    }
}
