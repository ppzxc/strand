package io.github.ppzxc.strand.test.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ExecutionPathsTest {

    @Test
    void pathsAreCoreNioNettyInReportOrder() {
        final List<String> names = new ArrayList<>();
        for (final ExecutionPath path : ExecutionPaths.all()) {
            names.add(path.name());
        }

        assertThat(names)
                .containsExactly(ConformanceReport.CORE_PATH, ConformanceReport.NIO_PATH, ConformanceReport.NETTY_PATH);
    }

    @Test
    void aPathIsFoundByItsName() {
        assertSoftly(softly -> {
            softly.assertThat(ExecutionPaths.named("netty")).isSameAs(ExecutionPaths.NETTY);
            softly.assertThat(ExecutionPaths.named("nio")).isSameAs(ExecutionPaths.NIO);
            softly.assertThat(ExecutionPaths.named("core")).isSameAs(ExecutionPaths.CORE);
        });
    }

    @Test
    void anUnknownNameIsRejectedInsteadOfFallingBackToAnotherPath() {
        assertThatThrownBy(() -> ExecutionPaths.named("integrated")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyPathReportsAnUnsupportedVectorWithoutRunningIt() {
        final ConformanceVector future = new ConformanceVector(
                "v",
                "d",
                Arrays.asList("req-ping-ack-reply"),
                JsonParser.parseString("{\"role\":\"server\",\"established\":true,\"future_setup\":1}")
                        .getAsJsonObject(),
                new ArrayList<>());

        for (final ExecutionPath path : ExecutionPaths.all()) {
            assertThat(path.evaluate(future, "v").status()).as(path.name()).isEqualTo(VectorOutcome.Status.UNSUPPORTED);
        }
    }
}
