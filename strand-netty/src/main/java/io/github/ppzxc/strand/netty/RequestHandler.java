package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

@FunctionalInterface
public interface RequestHandler {

    @SuppressFBWarnings(
            value = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            justification =
                    "The callback contract permits checked application failures, which the engine reports through the request failure path.")
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    void handle(IncomingRequest request) throws Exception;
}
