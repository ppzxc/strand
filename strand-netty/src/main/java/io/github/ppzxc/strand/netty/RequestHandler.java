package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

@FunctionalInterface
@NullMarked
public interface RequestHandler {

    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    void handle(IncomingRequest request) throws Exception;
}
