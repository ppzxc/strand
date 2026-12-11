package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class CheckObjects {

    private CheckObjects() {}

    static JsonObject object(final Check check, final String path, final JsonElement element, final Shape shape) {
        if (!element.isJsonObject()) {
            throw check.failAt(path, "객체여야 한다");
        }
        final JsonObject object = element.getAsJsonObject();
        checkShape(check, path, object, shape);
        for (final String name : object.keySet()) {
            shape.checkOf(name).check(check, Check.child(path, name), object.get(name));
        }
        return object;
    }

    static void checkShape(final Check check, final String path, final JsonObject object, final Shape shape) {
        for (final String name : object.keySet()) {
            if (!shape.declares(name)) {
                throw check.failAt(path, "알 수 없는 필드: " + name);
            }
        }
        for (final String name : shape.requiredNames()) {
            if (!object.has(name)) {
                throw check.failAt(path, "필수 필드 누락: " + name);
            }
        }
    }

    static JsonElement tag(final Check check, final String path, final JsonElement element, final String tagField) {
        if (!element.isJsonObject()) {
            throw check.failAt(path, "객체여야 한다");
        }
        final JsonElement tag = element.getAsJsonObject().get(tagField);
        if (tag == null) {
            throw check.failAt(path, "필수 필드 누락: " + tagField);
        }
        return tag;
    }

    static JsonObject objectNamedBy(
            final Check check,
            final String path,
            final JsonElement element,
            final String tagField,
            final String tagLabel,
            final Map<String, Shape> shapesByName) {
        final String tagPath = Check.child(path, tagField);
        final String name = CheckText.string(check, tagPath, tag(check, path, element, tagField));
        return object(check, path, element, shapeFor(check, tagPath, tagLabel, shapesByName, name));
    }

    static Shape shapeFor(
            final Check check,
            final String tagPath,
            final String tagLabel,
            final Map<String, Shape> shapesByName,
            final String name) {
        final Shape shape = shapesByName.get(name);
        if (shape == null) {
            throw check.failAt(tagPath, "알 수 없는 " + tagLabel + ": " + name);
        }
        return shape;
    }
}
