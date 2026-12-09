package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

@FunctionalInterface
@NullMarked
public interface ConnectionHandlerFactory {

    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    PreparedHandler create(NettyStrandConnection connection) throws Exception;
}
