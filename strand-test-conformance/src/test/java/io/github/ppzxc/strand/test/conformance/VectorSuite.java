package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DynamicTest;

@NullMarked
final class VectorSuite {

    static final String VECTORS_DIR_PROP = "strand.conformance.vectors.dir";

    private VectorSuite() {}

    static Path defaultDirectory() {
        final String dir = System.getProperty(VECTORS_DIR_PROP);
        if (dir == null) {
            throw new IllegalStateException("시스템 프로퍼티 " + VECTORS_DIR_PROP + "가 없다");
        }
        return Paths.get(dir);
    }

    static Stream<DynamicTest> dynamicTests(final Path directory) {
        final List<Path> files = jsonFiles(directory);
        assertThat(files).as("벡터 파일이 하나도 없다: %s", directory.toAbsolutePath()).isNotEmpty();
        final List<DynamicTest> tests = new ArrayList<>();
        for (final Path file : files) {

            final String name = fileKey(file);
            for (final ConformanceVector vector : VectorLoader.load(file)) {
                final String vectorId = name + "/" + vector.id();
                tests.add(DynamicTest.dynamicTest(vectorId, () -> {
                    final VectorOutcome core = ExecutionPaths.CORE.evaluate(vector, vectorId);
                    final VectorOutcome nio = ExecutionPaths.NIO.evaluate(vector, vectorId);
                    final VectorOutcome netty = ExecutionPaths.NETTY.evaluate(vector, vectorId);
                    final VectorOutcome outcome = ConformanceReport.integratedOutcome(vectorId, core, nio, netty);
                    assertThat(outcome.status())
                            .as("벡터 %s (%s): %s", vectorId, outcome.status(), outcome.details())
                            .isEqualTo(VectorOutcome.Status.PASS);
                }));
            }
        }
        return tests.stream();
    }

    static String fileKey(final Path file) {
        return Objects.requireNonNull(file.getFileName()).toString().replaceFirst("\\.json$", "");
    }

    static List<Path> jsonFiles(final Path directory) {
        try (Stream<Path> children = Files.list(directory)) {
            final List<Path> files = children.filter(path -> Objects.requireNonNull(path.getFileName())
                            .toString()
                            .endsWith(".json"))
                    .collect(Collectors.toList());
            Collections.sort(files);
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
