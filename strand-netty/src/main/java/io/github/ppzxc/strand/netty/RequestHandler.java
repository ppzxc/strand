package io.github.ppzxc.strand.netty;

@FunctionalInterface
public interface RequestHandler {

    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    void handle(IncomingRequest request) throws Exception;
}
