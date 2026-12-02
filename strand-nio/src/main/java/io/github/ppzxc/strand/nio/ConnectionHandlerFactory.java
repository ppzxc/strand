package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

/** Creates a request handler after connection preparation. */
@FunctionalInterface
@NullMarked
public interface ConnectionHandlerFactory {

    /// Creates the prepared request handler for an authenticated connection.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            reason =
                    "Factory callbacks may throw checked application failures that ConnectionEngine captures and reports as preparation failures; narrowing would reject supported callbacks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.SignatureDeclareThrowsException",
            reason =
                    "Factory callbacks may throw checked application failures that the engine reports as preparation failures; narrowing would break supported callbacks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    PreparedHandler create(NioStrandConnection connection) throws Exception;
}
