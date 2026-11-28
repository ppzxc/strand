package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

final class RawVectors {

    private static Snapshot snapshot;

    private RawVectors() {}

    static synchronized Map<String, JsonObject> byKey() {
        final Snapshot current = current();
        if (current.byKey == null) {
            final Map<String, JsonObject> result = new LinkedHashMap<>();
            for (final Path file : current.files) {
                for (final JsonObject vector : current.vectors(file)) {
                    put(
                            result,
                            VectorSuite.fileKey(file) + "/" + vector.get("id").getAsString(),
                            vector);
                }
            }
            current.byKey = Collections.unmodifiableMap(result);
        }
        return current.byKey;
    }

    static void put(final Map<String, JsonObject> target, final String key, final JsonObject vector) {
        if (target.put(key, vector) != null) {
            throw new IllegalStateException("벡터 키가 겹친다: " + key);
        }
    }

    static List<String> requirementsOf(final JsonObject vector) {
        if (!vector.has("requirements")) {
            throw new IllegalStateException("requirements가 없는 벡터: " + vector.get("id"));
        }
        final List<String> ids = new ArrayList<>();
        for (final JsonElement id : vector.getAsJsonArray("requirements")) {
            ids.add(id.getAsString());
        }
        return ids;
    }

    static Map<String, List<String>> requirementsByKey() {
        final Map<String, List<String>> result = new TreeMap<>();
        for (final Map.Entry<String, JsonObject> vector : byKey().entrySet()) {
            result.put(vector.getKey(), requirementsOf(vector.getValue()));
        }
        return result;
    }

    static SortedSet<String> referencedRequirements() {
        return referencedIn(requirementsByKey());
    }

    static SortedSet<String> referencedIn(final Map<String, List<String>> byVector) {
        final SortedSet<String> result = new TreeSet<>();
        for (final List<String> ids : byVector.values()) {
            result.addAll(ids);
        }
        return result;
    }

    static synchronized List<Path> files() {
        return current().files;
    }

    static synchronized List<JsonObject> vectors(final Path file) {
        return current().vectors(file);
    }

    private static synchronized Snapshot current() {
        final Path directory = VectorSuite.defaultDirectory();
        if (snapshot == null || !snapshot.directory.equals(directory)) {
            snapshot = new Snapshot(directory);
        }
        return snapshot;
    }

    private static final class Snapshot {
        final Path directory;
        final List<Path> files;
        final Map<Path, List<JsonObject>> vectorsByFile = new HashMap<>();
        Map<String, JsonObject> byKey;

        Snapshot(final Path directory) {
            this.directory = directory;
            this.files = Collections.unmodifiableList(VectorSuite.jsonFiles(directory));
        }

        List<JsonObject> vectors(final Path file) {
            return vectorsByFile.computeIfAbsent(file, RawVectors::read);
        }
    }

    private static List<JsonObject> read(final Path file) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            final List<JsonObject> result = new ArrayList<>();
            for (final JsonElement v :
                    JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("vectors")) {
                result.add(v.getAsJsonObject());
            }
            return Collections.unmodifiableList(result);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
