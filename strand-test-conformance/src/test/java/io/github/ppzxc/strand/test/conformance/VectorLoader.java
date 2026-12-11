package io.github.ppzxc.strand.test.conformance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class VectorLoader {

    private VectorLoader() {}

    static List<ConformanceVector> load(final Path file) {
        try {
            return parse(
                    Objects.requireNonNull(file.getFileName()).toString(),
                    new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<ConformanceVector> parse(final String fileName, final String json) {
        final Check fileCheck = Check.forFile(fileName);
        if (Java8Strings.isEmptyAfterTrim(json)) {
            throw fileCheck.fail("파일이 비어 있다");
        }
        final JsonObject file =
                CheckObjects.object(fileCheck, Check.ROOT, StrictJson.read(fileName, json), VectorSchema.FILE);

        final List<ConformanceVector> result = new ArrayList<>();
        final Set<String> ids = new HashSet<>();
        final JsonArray vectors = file.getAsJsonArray("vectors");
        for (int index = 0; index < vectors.size(); index++) {
            final ConformanceVector vector = parseVector(fileName, index, vectors.get(index));
            if (!ids.add(vector.id())) {
                throw Check.forVector(fileName, index, vector.id()).fail("id 중복");
            }
            result.add(vector);
        }
        return result;
    }

    private static ConformanceVector parseVector(final String fileName, final int index, final JsonElement element) {
        final Check check = Check.forVector(fileName, index, element);
        final JsonObject vector = CheckObjects.object(check, Check.ROOT, element, VectorSchema.VECTOR);
        VectorCrossCheck.check(check, vector);

        final List<String> requirements = new ArrayList<>();
        for (final JsonElement id : vector.getAsJsonArray("requirements")) {
            requirements.add(id.getAsString());
        }
        final List<JsonObject> steps = new ArrayList<>();
        for (final JsonElement step : vector.getAsJsonArray("steps")) {
            steps.add(step.getAsJsonObject());
        }
        return new ConformanceVector(
                vector.get("id").getAsString(),
                vector.get("description").getAsString(),
                requirements,
                vector.getAsJsonObject("setup"),
                steps);
    }
}
