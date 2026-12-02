package io.github.ppzxc.strand.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@NullMarked
class TestsAreNamedByFileNameWithoutExtensionAndIdTest {

    @Test
    void testsAreNamedByFileNameWithoutExtensionAndId(@TempDir final Path dir) throws IOException {
        VectorConformanceTest.writeFile(dir, "streams.json", "b-one", "a-two");
        VectorConformanceTest.writeFile(dir, "framing.json", "x");

        assertThat(VectorConformanceTest.names(dir)).containsExactly("framing/x", "streams/b-one", "streams/a-two");
    }

    @Test
    void sameIdInDifferentFilesIsAllowed(@TempDir final Path dir) throws IOException {
        VectorConformanceTest.writeFile(dir, "one.json", "a");
        VectorConformanceTest.writeFile(dir, "two.json", "a");

        assertThat(VectorConformanceTest.names(dir)).containsExactly("one/a", "two/a");
    }

    @Test
    void addingAVectorFileDoesNotBreakExistingTests(@TempDir final Path dir) throws IOException {
        VectorConformanceTest.writeFile(dir, "one.json", "a");
        final List<String> before = VectorConformanceTest.names(dir);

        VectorConformanceTest.writeFile(dir, "two.json", "b");

        assertThat(VectorConformanceTest.names(dir)).containsAll(before).hasSize(before.size() + 1);
    }

    @Test
    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason = "The dynamic test is executed through JUnit's executable handle.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void vectorsAreExecutedAndMismatchesFail(@TempDir final Path dir) throws IOException {

        final String vector = "{\"id\":\"x\",\"description\":\"d\",\"requirements\":[\"req-ping-ack-reply\"],"
                + "\"setup\":{\"role\":\"server\",\"established\":true},"
                + "\"steps\":[{\"kind\":\"recv\",\"hex\":\"00\",\"send\":[],"
                + "\"events\":[{\"event\":\"closed\"}]}]}";
        Files.write(
                dir.resolve("sample.json"),
                ("{\"format\":2,\"vectors\":[" + vector + "]}").getBytes(StandardCharsets.UTF_8));
        final DynamicTest test = VectorSuite.dynamicTests(dir).findFirst().get();

        assertThatThrownBy(() -> test.getExecutable().execute()).isInstanceOf(AssertionError.class);
    }

    @Test
    void invalidVectorFileFailsInsteadOfBeingSkipped(@TempDir final Path dir) throws IOException {
        Files.write(dir.resolve("bad.json"), "[]".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> VectorSuite.dynamicTests(dir)).isInstanceOf(InvalidVectorException.class);
    }
}
