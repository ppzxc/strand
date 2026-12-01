package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

/// Verifies credentials supplied during connection setup.
@FunctionalInterface
@NullMarked
public interface CredentialVerifier {

    /// Verifies credentials and returns the authentication decision.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    @PolicyException(
            rule = "THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION",
            reason =
                    "Verifier callbacks may throw checked provider failures that ConnectionEngine captures and reports through authentication failure handling; narrowing would reject supported callbacks.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.SignatureDeclareThrowsException",
            reason =
                    "Verifier callbacks support checked provider failures; narrowing the signature rejects supported implementations.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    AuthenticationResult verify(Credentials credentials) throws Exception;
}
