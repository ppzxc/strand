package io.github.ppzxc.strand.examples;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ExamplesUseTheTransportModuleTest {

    private static final Path SOURCES = Paths.get("src", "main", "java", "io", "github", "ppzxc", "strand", "examples");

    private static final Pattern DIRECT_CALL =
            Pattern.compile("Endpoint\\.client\\(|Endpoint\\.server\\(|\\.receive\\(|\\.receiveMessage\\(|"
                    + "\\.advance\\(|\\.drainMessages\\(|\\.drainEvents\\(|\\.nextDeadline\\(|\\.disconnect\\(");

    private static List<Path> exampleSources() throws IOException {
        try (Stream<Path> files = Files.list(SOURCES)) {
            return files.filter(path -> path.toString().endsWith(".java")).collect(Collectors.toList());
        }
    }

    @Test
    void theTcpExamplesAndTheAppApiExamplesExist() throws IOException {
        assertThat(exampleSources())
                .extracting(path -> Objects.requireNonNull(path.getFileName()).toString())
                .contains(
                        "TcpClientExample.java",
                        "ServerExample.java",
                        "NioAppExample.java",
                        "NettyAppExample.java",
                        "NettyWebSocketExample.java");
    }

    @Test
    void onlyTheNettyModuleHasAWebSocketExample() throws IOException {

        assertThat(exampleSources())
                .extracting(path -> Objects.requireNonNull(path.getFileName()).toString())
                .filteredOn(name -> name.contains("WebSocket"))
                .containsExactly("NettyWebSocketExample.java");
    }

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason =
                    "Each source file must be decoded and scanned independently; these allocations are limited to small test inputs.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void noExampleImportsAnInternalPackage() throws IOException {
        final Pattern internalImport = Pattern.compile("(?m)^import\\s+(static\\s+)?[\\w.]*\\.internal\\.");
        for (final Path source : exampleSources()) {
            assertThat(internalImport
                            .matcher(new String(Files.readAllBytes(source), StandardCharsets.UTF_8))
                            .find())
                    .as(source.getFileName() + "가 internal 패키지를 import한다")
                    .isFalse();
        }
    }

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason =
                    "Each source file must be decoded and scanned independently; these allocations are limited to small test inputs.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void noExampleReferencesTheEndpointTypeItself() throws IOException {

        final Pattern endpointType = Pattern.compile("\\bEndpoint\\b");
        for (final Path source : exampleSources()) {
            assertThat(endpointType
                            .matcher(new String(Files.readAllBytes(source), StandardCharsets.UTF_8))
                            .find())
                    .as(source.getFileName() + "가 Endpoint 타입을 참조한다")
                    .isFalse();
        }
    }

    @SuppressWarnings("PMD.AvoidInstantiatingObjectsInLoops")
    @PolicyException(
            rule = "PMD.AvoidInstantiatingObjectsInLoops",
            reason =
                    "Each source file must be decoded and scanned independently; these allocations are limited to small test inputs.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void noExampleCallsTheEndpointDirectly() throws IOException {
        for (final Path source : exampleSources()) {
            assertThat(DIRECT_CALL
                            .matcher(new String(Files.readAllBytes(source), StandardCharsets.UTF_8))
                            .find())
                    .as(source.getFileName() + "가 Endpoint 직접 호출을 포함한다")
                    .isFalse();
        }
    }
}
