package io.github.ppzxc.strand.nio.internal;

final class ExplicitClose {

    private ExplicitClose() {}

    static void close(final Passage passage) {
        passage.close();
    }
}
