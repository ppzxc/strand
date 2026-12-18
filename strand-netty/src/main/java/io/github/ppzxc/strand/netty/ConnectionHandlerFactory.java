package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;

@FunctionalInterface
public interface ConnectionHandlerFactory {

    @SuppressFBWarnings(
            value = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            justification =
                    "The callback contract permits checked application failures, which the engine reports through the preparation failure path.")
    @SuppressWarnings("PMD.SignatureDeclareThrowsException")
    PreparedHandler create(NettyStrandConnection connection) throws Exception;
}
