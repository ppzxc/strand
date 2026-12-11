package io.github.ppzxc.strand.test.conformance;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ExecutionPaths {

    static final ExecutionPath CORE = new MediumPath(ConformanceReport.CORE_PATH, VectorRunner.DIRECT);

    static final ExecutionPath NIO = new NioPath();

    static final ExecutionPath NETTY = new MediumPath(ConformanceReport.NETTY_PATH, NettyMessageWireHarness.MEDIUM);

    private static final List<ExecutionPath> ALL_PATHS = Collections.unmodifiableList(Arrays.asList(CORE, NIO, NETTY));

    private ExecutionPaths() {}

    static List<ExecutionPath> all() {
        return ALL_PATHS;
    }

    static ExecutionPath named(final String name) {
        for (final ExecutionPath path : ALL_PATHS) {
            if (path.name().equals(name)) {
                return path;
            }
        }
        throw new IllegalArgumentException("알 수 없는 실행 경로: " + name);
    }

    private static final class MediumPath implements ExecutionPath {
        private final String pathName;
        private final VectorRunner.Medium medium;

        private MediumPath(final String name, final VectorRunner.Medium medium) {
            this.pathName = name;
            this.medium = medium;
        }

        @Override
        public String name() {
            return pathName;
        }

        @Override
        public List<String> unsupportedFeatures(final ConformanceVector vector) {
            return VectorPreflight.unsupportedFeatures(vector, medium);
        }

        @Override
        public VectorOutcome evaluate(final ConformanceVector vector, final String vectorId) {
            return VectorRunner.evaluate(vector, vectorId, medium);
        }
    }

    private static final class NioPath implements ExecutionPath {
        @Override
        public String name() {
            return ConformanceReport.NIO_PATH;
        }

        @Override
        public List<String> unsupportedFeatures(final ConformanceVector vector) {
            return NioVectorRunner.unsupportedFeatures(vector);
        }

        @Override
        public VectorOutcome evaluate(final ConformanceVector vector, final String vectorId) {
            return NioVectorRunner.evaluate(vector, vectorId);
        }
    }
}
