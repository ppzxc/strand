package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

/// Processes requests received by a Netty server.
@FunctionalInterface
@NullMarked
public interface RequestHandler {

    /// Processes one incoming request; callback failures become internal request failures.
    @SuppressWarnings("THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION")
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            reason =
                    "Request callbacks may throw checked application failures that ConnectionEngine captures and handles as failed requests; narrowing would reject supported callbacks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void handle(IncomingRequest request) throws Exception;
}
