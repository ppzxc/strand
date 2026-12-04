package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

/** Handles a request received over a Strand connection. */
@FunctionalInterface
@NullMarked
public interface RequestHandler {

    /// Processes one incoming request; callback failures become internal
    /// request failures.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    void handle(IncomingRequest request) throws Exception;
}
