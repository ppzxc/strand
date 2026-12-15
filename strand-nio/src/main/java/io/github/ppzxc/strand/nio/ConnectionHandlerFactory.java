package io.github.ppzxc.strand.nio;

@FunctionalInterface
public interface ConnectionHandlerFactory {

    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    PreparedHandler create(NioStrandConnection connection) throws Exception;
}
