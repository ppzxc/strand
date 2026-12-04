package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Creates a handler for an authenticated connection.
@FunctionalInterface
@NullMarked
public interface ConnectionHandlerFactory {

    /// Creates the prepared request handler for an authenticated connection.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    PreparedHandler create(NettyStrandConnection connection) throws Exception;
}
