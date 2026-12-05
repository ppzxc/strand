package io.github.ppzxc.strand.nio;

import org.jspecify.annotations.NullMarked;

/** Creates a request handler after connection preparation. */
@FunctionalInterface
@NullMarked
public interface ConnectionHandlerFactory {

    /// Creates the prepared request handler for an authenticated connection.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    PreparedHandler create(NioStrandConnection connection) throws Exception;
}
