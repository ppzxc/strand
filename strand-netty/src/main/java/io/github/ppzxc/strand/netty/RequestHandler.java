package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Processes requests received by a Netty server.
@FunctionalInterface
@NullMarked
public interface RequestHandler {

    /// Processes one incoming request; callback failures become internal
    /// request failures.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    void handle(IncomingRequest request) throws Exception;
}
