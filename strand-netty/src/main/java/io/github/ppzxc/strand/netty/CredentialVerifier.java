package io.github.ppzxc.strand.netty;

import org.jspecify.annotations.NullMarked;

/// Verifies credentials supplied during connection setup.
@FunctionalInterface
@NullMarked
public interface CredentialVerifier {

    /// Verifies credentials and returns the authentication decision.
    @SuppressWarnings({"THROWS_METHOD_THROWS_CLAUSE_BASIC_EXCEPTION", "PMD.SignatureDeclareThrowsException"})
    AuthenticationResult verify(Credentials credentials) throws Exception;
}
