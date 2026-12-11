package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestReporter;

@NullMarked
@SuppressWarnings("PMD.LawOfDemeter")
class VectorConformanceTest {

    static void writeFile(final Path dir, final String name, final String... ids) throws IOException {
        final String vectors = Stream.of(ids)
                .map(id -> String.format(
                        "{\"id\":\"%s\",\"description\":\"d\",\"requirements\":[\"req-ping-ack-reply\"],"
                                + "\"setup\":{\"role\":\"server\",\"established\":true},"
                                + "\"steps\":[{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],\"events\":[]}]}",
                        id))
                .collect(Collectors.joining(","));
        Files.write(
                dir.resolve(name), ("{\"format\":2,\"vectors\":[" + vectors + "]}").getBytes(StandardCharsets.UTF_8));
    }

    static List<String> names(final Path dir) {
        return VectorSuite.dynamicTests(dir).map(DynamicTest::getDisplayName).collect(Collectors.toList());
    }

    @Test
    void realVectorFilesPassTheLoader() {
        final List<Path> files = VectorSuite.jsonFiles(VectorSuite.defaultDirectory());
        assertSoftly(softly -> {
            softly.assertThat(files).isNotEmpty();
            for (final Path file : files) {
                softly.assertThat(VectorLoader.load(file))
                        .as(Objects.requireNonNull(file.getFileName()).toString())
                        .isNotEmpty();
            }
        });
    }

    @TestFactory
    Stream<DynamicTest> vectors() {
        assertThat(executionPath())
                .isIn(
                        ConformanceReport.INTEGRATED_PATH,
                        ConformanceReport.CORE_PATH,
                        ConformanceReport.NIO_PATH,
                        ConformanceReport.NETTY_PATH);
        return Stream.of(executionPath())
                .filter(ConformanceReport.INTEGRATED_PATH::equals)
                .flatMap(path -> VectorSuite.dynamicTests(VectorSuite.defaultDirectory()));
    }

    @Test
    @SuppressWarnings("PMD.UseConcurrentHashMap")
    void integratedExecutionPathReportHasNoFailuresOrUnsupportedVectors(final TestReporter reporter) {
        Assumptions.assumeTrue(Objects.equals(executionPath(), "integrated"));
        final List<VectorOutcome> coreOutcomes = new ArrayList<>();
        final List<VectorOutcome> nioOutcomes = new ArrayList<>();
        final List<VectorOutcome> nettyOutcomes = new ArrayList<>();
        for (final Path file : VectorSuite.jsonFiles(VectorSuite.defaultDirectory())) {
            final String fileKey = VectorSuite.fileKey(file);
            for (final ConformanceVector vector : VectorLoader.load(file)) {
                final String vectorId = fileKey + "/" + vector.id();
                coreOutcomes.add(ExecutionPaths.CORE.evaluate(vector, vectorId));
                nioOutcomes.add(ExecutionPaths.NIO.evaluate(vector, vectorId));
                nettyOutcomes.add(ExecutionPaths.NETTY.evaluate(vector, vectorId));
            }
        }
        final Map<String, List<VectorOutcome>> outcomesByPath = new LinkedHashMap<>();
        outcomesByPath.put(ConformanceReport.CORE_PATH, coreOutcomes);
        outcomesByPath.put(ConformanceReport.NIO_PATH, nioOutcomes);
        outcomesByPath.put(ConformanceReport.NETTY_PATH, nettyOutcomes);
        final ConformanceReport coreReport = ConformanceReport.forPath(ConformanceReport.CORE_PATH, coreOutcomes);
        final ConformanceReport nioReport = ConformanceReport.forPath(ConformanceReport.NIO_PATH, nioOutcomes);
        final ConformanceReport nettyReport = ConformanceReport.forPath(ConformanceReport.NETTY_PATH, nettyOutcomes);
        final ConformanceReport integrated = ConformanceReport.integrated(outcomesByPath);

        reporter.publishEntry(ConformanceReport.CORE_PATH, coreReport.summary());
        reporter.publishEntry(ConformanceReport.NIO_PATH, nioReport.summary());
        reporter.publishEntry(ConformanceReport.NETTY_PATH, nettyReport.summary());
        reporter.publishEntry(ConformanceReport.INTEGRATED_PATH, "전체 적합성 결과: " + integrated.summary());

        final int vectorCount = VectorSuite.jsonFiles(VectorSuite.defaultDirectory()).stream()
                .mapToInt(file -> VectorLoader.load(file).size())
                .sum();
        assertSoftly(softly -> {
            softly.assertThat(coreReport.count(VectorOutcome.Status.FAIL))
                    .as("core 경로 결과: %s", coreReport.summary())
                    .isZero();
            softly.assertThat(nioReport.count(VectorOutcome.Status.FAIL))
                    .as("nio 경로 결과: %s", nioReport.summary())
                    .isZero();
            softly.assertThat(nettyReport.count(VectorOutcome.Status.FAIL))
                    .as("netty 경로 결과: %s", nettyReport.summary())
                    .isZero();
            softly.assertThat(coreOutcomes).hasSize(vectorCount);
            softly.assertThat(nioOutcomes).hasSize(vectorCount);
            softly.assertThat(nettyOutcomes).hasSize(vectorCount);
            softly.assertThat(integrated.passes())
                    .as("통합 적합성 결과: %s", integrated.summary())
                    .isTrue();
        });
    }

    @Test
    void nettyPathPassesEveryWebSocketVectorAndReportsTheRestUnsupported() {
        assertSoftly(softly -> {
            final List<Boolean> webSocketVectors = new ArrayList<>();
            for (final Path file : VectorSuite.jsonFiles(VectorSuite.defaultDirectory())) {
                for (final ConformanceVector vector : VectorLoader.load(file)) {
                    final VectorOutcome outcome =
                            ExecutionPaths.NETTY.evaluate(vector, VectorSuite.fileKey(file) + "/" + vector.id());
                    final boolean webSocket = vector.setup().has("transport")
                            && Objects.equals(vector.setup().get("transport").getAsString(), VectorSchema.WEBSOCKET);
                    webSocketVectors.add(webSocket);
                    softly.assertThat(outcome.status() == VectorOutcome.Status.PASS)
                            .as("%s: %s", outcome.vectorId(), outcome.details())
                            .isEqualTo(webSocket);
                    softly.assertThat(webSocket || outcome.status() == VectorOutcome.Status.UNSUPPORTED)
                            .as("%s: %s", outcome.vectorId(), outcome.details())
                            .isTrue();
                }
            }
            softly.assertThat(webSocketVectors).contains(true);
        });
    }

    @Test
    void webSocketCloseVectorsAreUnsupportedOnCoreAndPassOnNetty() {
        assertSoftly(softly -> {
            int closeVectors = 0;
            for (final Path file : VectorSuite.jsonFiles(VectorSuite.defaultDirectory())) {
                final List<ConformanceVector> vectors = VectorLoader.load(file).stream()
                        .filter(vector -> vector.steps().toString().contains("WEBSOCKET_CLOSE"))
                        .collect(Collectors.toList());
                closeVectors += vectors.size();
                for (final ConformanceVector vector : vectors) {
                    final String vectorId = VectorSuite.fileKey(file) + "/" + vector.id();
                    softly.assertThat(ExecutionPaths.CORE
                                    .evaluate(vector, vectorId)
                                    .status())
                            .isEqualTo(VectorOutcome.Status.UNSUPPORTED);
                    softly.assertThat(ExecutionPaths.NETTY
                                    .evaluate(vector, vectorId)
                                    .status())
                            .isEqualTo(VectorOutcome.Status.PASS);
                }
            }
            softly.assertThat(closeVectors).isPositive();
        });
    }

    @Test
    void selectedExecutionPathReportHasNoFailuresOrUnsupportedVectors(final TestReporter reporter) {
        final String path = executionPath();
        Assumptions.assumeTrue(!Objects.equals(path, ConformanceReport.INTEGRATED_PATH));
        final ExecutionPath executionPath = ExecutionPaths.named(path);
        final List<VectorOutcome> outcomes = new ArrayList<>();
        for (final Path file : VectorSuite.jsonFiles(VectorSuite.defaultDirectory())) {
            final String fileKey = VectorSuite.fileKey(file);
            for (final ConformanceVector vector : VectorLoader.load(file)) {
                final String vectorId = fileKey + "/" + vector.id();
                outcomes.add(executionPath.evaluate(vector, vectorId));
            }
        }
        final ConformanceReport report = ConformanceReport.forPath(path, outcomes);
        reporter.publishEntry(path, report.summary());

        assertThat(report.passes())
                .as("%s 실행 경로 적합성 결과: %s", path, report.summary())
                .isTrue();
    }

    static String executionPath() {
        return System.getProperty("strand.conformance.execution.path", ConformanceReport.INTEGRATED_PATH);
    }

    @Test
    void defaultDirectoryIsAnAbsolutePathPassedByTheBuild() {
        assertThat(VectorSuite.defaultDirectory()).isAbsolute().isDirectory().hasFileName("vectors");
    }
}
