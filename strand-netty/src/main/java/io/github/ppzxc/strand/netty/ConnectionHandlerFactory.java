package io.github.ppzxc.strand.netty;

@FunctionalInterface
public interface ConnectionHandlerFactory {

    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    PreparedHandler create(NettyStrandConnection connection) throws Exception;
}
