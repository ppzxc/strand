package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonElement;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class Check {

    static final String ROOT = "";

    static final Pattern REQUIREMENT_ID = Pattern.compile("req-[a-z0-9]+(-[a-z0-9]+)*");

    private final String fileName;
    private final String location;

    private Check(final String fileName, final String location) {
        this.fileName = fileName;
        this.location = location;
    }

    static Check forFile(final String fileName) {
        return new Check(fileName, "");
    }

    static Check forVector(final String fileName, final int index, final JsonElement element) {
        String identifier = "";
        if (element.isJsonObject() && isString(element.getAsJsonObject().get("id"))) {
            identifier = element.getAsJsonObject().get("id").getAsString();
        }
        return forVector(fileName, index, identifier);
    }

    static Check forVector(final String fileName, final int index, final String vectorId) {
        final String location = vectorId.isEmpty() ? "[" + index + "]" : "[" + index + "](id=" + vectorId + ")";
        return new Check(fileName, location);
    }

    InvalidVectorException fail(final String message) {
        return new InvalidVectorException(fileName + ": " + (location.isEmpty() ? "" : location + " ") + message);
    }

    InvalidVectorException fail(final String message, final Throwable cause) {
        return new InvalidVectorException(
                fileName + ": " + (location.isEmpty() ? "" : location + " ") + message, cause);
    }

    InvalidVectorException failAt(final String path, final String message) {
        return Objects.equals(path, ROOT) ? fail(message) : fail(path + ": " + message);
    }

    static String child(final String path, final String name) {
        return Objects.equals(path, ROOT) ? name : path + "." + name;
    }

    static String item(final String path, final int index) {
        return path + "[" + index + "]";
    }

    static boolean isString(final @Nullable JsonElement value) {
        return value != null
                && value.isJsonPrimitive()
                && value.getAsJsonPrimitive().isString();
    }
}
