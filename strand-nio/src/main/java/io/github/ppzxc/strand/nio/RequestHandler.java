package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

/** Handles a request received over a Strand connection. */
@FunctionalInterface
@NullMarked
public interface RequestHandler {

    /// Processes one incoming request; callback failures become internal
    /// request failures.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            reason =
                    "Request callbacks may throw checked application failures that ConnectionEngine captures and handles as failed requests; narrowing would reject supported callbacks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.SignatureDeclareThrowsException",
            reason =
                    "Request callbacks may throw checked application failures handled as failed requests; narrowing would break supported callbacks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void handle(IncomingRequest request) throws Exception;
}
