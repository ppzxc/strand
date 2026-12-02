package io.github.ppzxc.strand.conformance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.ppzxc.strand.api.PolicyException;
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
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
@PolicyException(
        rule = "PMD.LawOfDemeter",
        reason =
                "This test-only vector loader reads its private snapshot and Gson values; no Strand module boundary is crossed.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class RawVectors {

    private static final SnapshotHolder SNAPSHOT = new SnapshotHolder();

    private static final ReentrantLock CACHE_LOCK = new ReentrantLock();

    private RawVectors() {}

    @SuppressWarnings("PMD.UseConcurrentHashMap")
    @PolicyException(
            rule = "PMD.UseConcurrentHashMap",
            reason = "The vector index is assembled in file order inside the private cache lock.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Map<String, JsonObject> byKey() {
        CACHE_LOCK.lock();
        try {
            final Snapshot current = current();
            if (current.byKey == null) {
                final Map<String, JsonObject> result = new LinkedHashMap<>();
                for (final Path file : current.files) {
                    for (final JsonObject vector : current.vectors(file)) {
                        put(
                                result,
                                VectorSuite.fileKey(file) + "/"
                                        + vector.get("id").getAsString(),
                                vector);
                    }
                }
                current.byKey = Collections.unmodifiableMap(result);
            }
            return current.byKey;
        } finally {
            CACHE_LOCK.unlock();
        }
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
        final SortedMap<String, List<String>> result = new TreeMap<>();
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

    static List<Path> files() {
        CACHE_LOCK.lock();
        try {
            return current().files;
        } finally {
            CACHE_LOCK.unlock();
        }
    }

    static List<JsonObject> vectors(final Path file) {
        CACHE_LOCK.lock();
        try {
            return current().vectors(file);
        } finally {
            CACHE_LOCK.unlock();
        }
    }

    private static Snapshot current() {
        CACHE_LOCK.lock();
        try {
            final Path directory = VectorSuite.defaultDirectory();
            if (SNAPSHOT.snapshot == null || !SNAPSHOT.snapshot.directory.equals(directory)) {
                SNAPSHOT.snapshot = new Snapshot(directory);
            }
            return SNAPSHOT.snapshot;
        } finally {
            CACHE_LOCK.unlock();
        }
    }

    private static final class SnapshotHolder {
        @Nullable
        Snapshot snapshot;
    }

    private static final class Snapshot {
        final Path directory;
        final List<Path> files;

        @SuppressWarnings("PMD.UseConcurrentHashMap")
        @PolicyException(
                rule = "PMD.UseConcurrentHashMap",
                reason = "Vector cache access is serialized by RawVectors' private cache lock.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        final Map<Path, List<JsonObject>> vectorsByFile = new HashMap<>();

        @Nullable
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
